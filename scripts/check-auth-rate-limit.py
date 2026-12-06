"""Exercise the shipped Nginx auth limit with an isolated TLS proxy and dummy upstream.

Requires Docker, Python 3 and OpenSSL. No real accounts, tokens, database or public ports.
"""
import http.client
import json
import os
from pathlib import Path
import shutil
import ssl
import subprocess
import tempfile
import time
import uuid


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True, stderr=subprocess.STDOUT).strip()


def main():
    name = "oma-rate-" + uuid.uuid4().hex[:12]
    image = "nginx:stable-alpine"
    root = Path(__file__).resolve().parent.parent
    openssl = shutil.which("openssl")
    if not openssl and os.name == "nt":
        openssl = r"C:\Program Files\Git\usr\bin\openssl.exe"
    if not openssl or not Path(openssl).exists():
        raise RuntimeError("OpenSSL must be installed to generate the disposable TLS fixture")
    with tempfile.TemporaryDirectory(prefix="oma-rate-") as directory:
        fixture = Path(directory)
        subprocess.run([openssl, "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                        "-subj", "/CN=api.example.com", "-keyout", str(fixture / "privkey.pem"),
                        "-out", str(fixture / "fullchain.pem")], check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        config = (root / "deploy/nginx/order-management.conf").read_text(encoding="utf-8")
        # Only the upstream address differs; use the actual TLS, location and limit directives.
        (fixture / "proxy.conf").write_text(config.replace("127.0.0.1:8080", "upstream:80"), encoding="utf-8")
        (fixture / "upstream.conf").write_text('server { listen 80; location / { return 200 "fixture"; } }\n')
        try:
            docker("network", "create", name)
            docker("run", "-d", "--name", name + "-upstream", "--network", name,
                   "--network-alias", "upstream", "--mount",
                   f"type=bind,src={fixture / 'upstream.conf'},dst=/etc/nginx/conf.d/default.conf,readonly", image)
            docker("run", "-d", "--name", name + "-proxy", "--network", name,
                   "-p", "127.0.0.1::443", "--mount",
                   f"type=bind,src={fixture / 'proxy.conf'},dst=/etc/nginx/conf.d/default.conf,readonly",
                   "--mount", f"type=bind,src={fixture},dst=/etc/letsencrypt/live/api.example.com,readonly", image)
            deadline = time.monotonic() + 30
            while True:
                ports = json.loads(docker("inspect", "--format", '{{json .NetworkSettings.Ports}}', name + "-proxy"))
                if ports.get("443/tcp"):
                    break
                if time.monotonic() >= deadline:
                    raise RuntimeError("TLS fixture has no published port: " + docker("logs", name + "-proxy"))
                time.sleep(0.1)
            port = int(ports["443/tcp"][0]["HostPort"])
            context = ssl._create_unverified_context()  # Disposable self-signed fixture only.

            def request(path, forwarded="untrusted", method="POST"):
                connection = http.client.HTTPSConnection("127.0.0.1", port, context=context, timeout=3)
                try:
                    connection.request(method, path, headers={"X-Forwarded-For": forwarded})
                    response = connection.getresponse()
                    return response.status, dict(response.getheaders()), response.read()
                finally:
                    connection.close()

            deadline = time.monotonic() + 30
            while True:
                if time.monotonic() >= deadline:
                    raise RuntimeError("TLS fixture did not become ready: " + docker("logs", name + "-proxy"))
                try:
                    if request("/api/products", method="GET")[0] == 200:
                        break
                except (OSError, http.client.HTTPException):
                    if time.monotonic() >= deadline:
                        raise
                time.sleep(0.1)
            results = [request("/api/auth/login", f"192.0.2.{i}") for i in range(20)]
            assert any(status == 200 for status, _, _ in results), "Normal auth requests must reach upstream"
            limited = [(headers, body) for status, headers, body in results if status == 429]
            assert limited, "Burst must be limited despite forged forwarding headers"
            headers, body = limited[0]
            assert headers.get("Retry-After") == "1"
            assert json.loads(body)["status"] == 429
            assert request("/api/auth/register")[0] == 429, "Login/register must share the allowance"
            assert request("/api/products", method="GET")[0] == 200, "Catalog must remain accessible"
            assert request("/actuator/health", method="GET")[0] == 404
            deadline = time.monotonic() + 10
            while request("/api/auth/login")[0] != 200:
                assert time.monotonic() < deadline, "Auth allowance must recover"
                time.sleep(0.2)
            print("PASS: auth burst/429/Retry-After/shared allowance/spoof resistance/recovery/public catalog/protected health")
        finally:
            for container in (name + "-proxy", name + "-upstream"):
                subprocess.run(["docker", "rm", "-f", container], capture_output=True)
            subprocess.run(["docker", "network", "rm", name], capture_output=True)


if __name__ == "__main__":
    main()
