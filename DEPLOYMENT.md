# Deployment Runbook: Linux and Docker Compose

[README](README.md) · [Website verification](WEBSITE_IMPLEMENTATION.md) ? [Historical API evidence](PORTFOLIO_REVIEW.md)

This is a **single-server deployment baseline**, not a claim of high availability or security certification. No cloud account, paid resource, registry publication or public deployment is created by this repository. Use a Linux server you control, with Docker Engine + Compose v2, Git, curl, OpenSSL, Python 3 (secret initialization below) and a maintained Nginx installation. Allow capacity for the API's 1 GiB limit, PostgreSQL's 512 MiB limit, OS/proxy and image builds; measure actual workload before sizing. [Docker's Ubuntu installation guide](https://docs.docker.com/engine/install/ubuntu/) includes supported installation/firewall guidance. Only SSH and HTTPS/HTTP should be reachable from outside; database port 5432 and backend port 8080 are not public services.

**Current gate: do not expose this checkout publicly.** The [dependency security review](SECURITY_REVIEW.md) identifies additional vendor advisories beyond the three OSV matches, an unsupported OSS Boot 3.5 baseline, and a separate Boot 4 migration plan that has not been implemented or tested. Container/JDK/OS vulnerability scanning and external deployment security verification remain outstanding. The commands below are a reproducible deployment exercise, not production-readiness approval.

```mermaid
flowchart LR
    Client -->|HTTPS :443| Nginx[Host Nginx]
    Nginx -->|127.0.0.1:8080| API[Spring Boot prod]
    API -->|Private Compose network| PostgreSQL[(PostgreSQL 17 + named volume)]
```

## Profiles, image and database safety

| Configuration | Behavior |
| --- | --- |
| Common `application.yml` | JPA validate, Flyway enabled/checksums validated, clean/baseline/out-of-order disabled, safe Actuator, graceful shutdown |
| `dev` (default) | Existing local/Windows flow and optional Swagger; environment-provided secrets |
| `test` | Shared Spring integration fixtures activate this profile, supply ephemeral PostgreSQL/JWT credentials, disable bootstrap/scheduled expiration; MVC slices load only web beans |
| `prod` | Explicit DB coordinates/user/password, bounded Hikari pool, Swagger disabled regardless of development `API_DOCS_ENABLED`, INFO logging, forwarded headers ignored |

`compose.production.yaml` is **standalone**: do not merge it with `compose.yaml`, which publishes the development database port. Production uses a distinct stable project name (`order-management-prod`) and its own `order-management-prod_postgres_data` named volume. The database has no published port. The API binds only `127.0.0.1:${SERVER_PORT}:8080`; container port stays 8080. Its root filesystem is read-only, `/tmp` is a bounded tmpfs, Linux capabilities are dropped and privilege escalation is disabled. Dockerfile keeps the existing multi-stage Maven/Java 21 build and unit/MVC checks, runs the JVM as UID/GID 10001, handles SIGTERM directly, includes readiness health checking and a source revision label. The JVM uses a bounded fraction of container memory and exits on OOM; this is not a measured capacity guarantee.

On a **new empty production volume**, [init-app-user.sh](deploy/postgres/init-app-user.sh) creates the application DB role without superuser/role/database-creation/replication privileges. The separate PostgreSQL administrator initializes the cluster; the API only receives the application password. The app owns this database/schema so Flyway can apply DDL. Separating a migration-only owner from a narrower runtime role is a future hardening step. Initialization does not run again on an existing volume: changing `.env` does not rotate an existing DB password or recreate roles/data. Do not point this stack at a populated development volume and expect initialization to retrofit it.

## Build and first startup

Run these commands from the repository root on the server or a trusted build host. Choose a reviewed commit/tag; keep image artifacts from the previous release. A release checkout should be clean. Build locally on the server or transfer a verified image with `docker save`/`docker load`; an external registry is optional and must be configured separately.

```sh
git clone https://github.com/22127433/order-management-api.git
cd order-management-api
git checkout <REVIEWED_COMMIT_OR_TAG>
git status --short
# On a Java 21 build host; Docker is required for integration tests.
./mvnw -B -ntp verify -Pintegration
release=$(git rev-parse HEAD)
export API_IMAGE="order-management-api:$release"
docker build --build-arg "REVISION=$release" --tag "$API_IMAGE" .
# Optional isolated smoke verification; creates/removes only a generated oma-smoke-* stack.
sh scripts/smoke-production.sh "$API_IMAGE"
```

The Docker build runs unit/MVC checks again inside the builder; Testcontainers tests run outside the image. Tags based on Git commits are an operator convention, not a registry immutability guarantee. Record image IDs/digests and pin tested base/PostgreSQL digests for stricter reproducibility; Java/Alpine/PostgreSQL tags can receive updates. Never build secrets into layers or pass passwords as build arguments.

Create a new protected environment file **only on first installation**. This block refuses to overwrite an existing `.env`, generates independent random application/admin DB passwords and a 32-byte JWT key, and prints no secret values:

```sh
python3 - <<'PY'
import base64, os, pathlib, re, secrets
template = pathlib.Path('.env.example').read_text()
values = {
    'API_IMAGE': os.environ['API_IMAGE'],
    'POSTGRES_PASSWORD': secrets.token_hex(32),
    'POSTGRES_ADMIN_PASSWORD': secrets.token_hex(32),
    'JWT_SECRET_BASE64': base64.b64encode(secrets.token_bytes(32)).decode(),
}
for key, value in values.items():
    template = re.sub(r'^' + key + r'=.*$', lambda _: key + '=' + value, template, flags=re.M)
with open('.env', 'x', opener=lambda path, flags: os.open(path, flags, 0o600)) as output:
    output.write(template)
print('Created protected .env; secret values were not printed.')
PY
```

For the first administrator, edit this protected file with your editor: set `BOOTSTRAP_ADMIN_ENABLED=true` and your own `BOOTSTRAP_ADMIN_EMAIL`/`BOOTSTRAP_ADMIN_PASSWORD`. There is no default administrator. Registration remains CUSTOMER-only. Do not put credentials in shell commands, URLs, issue comments or Git. Before importing old data, set `ORDER_EXPIRATION_ENABLED=false` until legacy CREATED orders are reviewed; the scheduler otherwise applies its TTL to those orders too.

```sh
# Quiet validation does not print interpolated credentials.
docker compose --env-file .env -f compose.production.yaml config --quiet
docker compose --env-file .env -f compose.production.yaml up -d --wait --wait-timeout 180
docker compose --env-file .env -f compose.production.yaml ps
curl --fail --silent --show-error http://127.0.0.1:8080/actuator/health/readiness
curl --fail --silent --show-error http://127.0.0.1:8080/api/products
```

After confirming administrator login, set bootstrap to false and clear its password in `.env`, then run `up -d --wait --wait-timeout 180 api` with the **same env/file options above**. Recreating the container applies changed environment values; `restart` alone does not. The existing BCrypt account is retained. Keep `API_IMAGE` consistent with the release selected in `.env`; a shell-exported value overrides Compose's `.env`, so unset stale exports before later upgrades.

## HTTPS through the host reverse proxy

Use [deploy/nginx/order-management.conf](deploy/nginx/order-management.conf) as an Nginx `http`-context include, replacing **every** `api.example.com`, both certificate paths and the upstream port if `SERVER_PORT` changed. Obtain a real certificate with your approved ACME client/provider after setting DNS; configure and test automatic renewal. Certificate private keys belong on the server with restricted permissions, never in this repository or API image. The sample expects a certificate already present; it is not an ACME provisioning script. Nginx is installed on the host, so its `127.0.0.1` reaches the host-published API port.

```sh
sudo install -m 0644 deploy/nginx/order-management.conf /etc/nginx/conf.d/order-management.conf
# Edit domain/certificate/upstream values in the installed file before testing.
sudo nginx -t
sudo systemctl reload nginx
curl --fail --silent --show-error https://YOUR_REAL_DOMAIN/api/products
```

The sample redirects HTTP to a fixed HTTPS host, permits TLS 1.2/1.3, sets HSTS only on HTTPS, bounds request size and upstream timeouts, and disables upstream retries for mutating operations. It blocks Swagger and **all** Actuator paths externally. Internal probes still work over loopback; metrics require an ADMIN JWT and should be accessed via SSH/loopback, not published by the proxy. Production ignores forwarded headers; the sample overwrites/removes client-supplied forwarding values. Relative `Location` headers keep the current API contract. Default raw-URL access logging is disabled; protect Nginx error logs (which can contain request/client details) and define retention. See [Nginx TLS](https://nginx.org/en/docs/http/ngx_http_ssl_module.html) and [proxy directives](https://nginx.org/en/docs/http/ngx_http_proxy_module.html).

This repository does not issue certificates, configure DNS/firewalls, enforce rate limits or provide a zero-downtime load balancer. Docker's published-port/firewall behavior must be checked on the actual host, not inferred from a desktop test.

### Authentication rate limiting

The shipped Nginx include limits `/api/auth/` to an average **one request/second per TCP peer**, with a shared burst allowance of five for login and registration. Excess calls return JSON with status **429** and `Retry-After: 1`. The allowance recovers automatically; catalog requests use no such limit. Limits apply at the proxy, not to requests made directly to the loopback API. Keep the API port private.

The key uses `$binary_remote_addr`, not a client-supplied forwarding header. People sharing a NAT share the allowance. If another trusted proxy is added, configure trusted real-IP handling deliberately; never trust arbitrary `X-Forwarded-For`. This is basic per-IP throttling, not account lockout or complete distributed-abuse protection. Tune thresholds against legitimate traffic and protect Nginx error logs.

Run `python3 scripts/check-auth-rate-limit.py` (Windows: `py -3 ...`) with Docker and OpenSSL. It creates disposable containers/certificates, publishes only a random loopback TLS port, and tests normal requests, 429/Retry-After, shared allowance, spoof resistance, recovery, catalog access and management-route blocking against the actual proxy config. The dummy upstream has no accounts or database. Cleanup removes only its own containers/network.

## Secrets and operational configuration

`.env.example` contains empty secret placeholders only. Protect the real `.env` with mode 0600 and a non-world-writable parent directory; `.env*`, credential/key files and backup archives are excluded from Git/build context. Do not run `docker compose config` without `--quiet` or publish full `docker inspect`/environment output: container environment values are readable by host root/Docker administrators. Environment variables are the baseline here, not a secret vault. Use a protected operator secret store and limit Docker-group access; a future file-based/managed secret integration must be configured and tested explicitly.

Rotate the app DB password in PostgreSQL and the protected environment together during a maintenance window; changing the initialization variables alone has no effect on an existing cluster. Rotate the DB administrator separately. Rotating `JWT_SECRET_BASE64` invalidates all existing HS256 tokens because only one signing key is supported. Disable and clear one-time bootstrap credentials after use. Never expose DB credentials to Nginx or the internet. Recreate API containers to apply changed configuration.

## Backup, upgrades and rollback

The named volume survives container replacement and `compose down` without `--volumes`; a volume is **not** a backup. Do not use `down -v`, prune volumes or change PostgreSQL major versions against this production volume. Before each release and on an operator-controlled schedule:

```sh
# Run as the trusted deployment operator. The script prints the archive path, not credentials.
sh scripts/backup-db.sh "$PWD/.env" "$PWD/backups"
```

[backup-db.sh](scripts/backup-db.sh) runs PostgreSQL 17 `pg_dump -Fc` inside the DB container, writes a mode-0600 archive in a mode-0700 directory and removes partial output on failure. It does not stop the app or schedule itself. Dumps provide a consistent database snapshot, not continuous point-in-time recovery; see [PostgreSQL SQL dump guidance](https://www.postgresql.org/docs/17/backup-dump.html). Archives contain personal/business data and password hashes: encrypt them, transfer them off-host, restrict access, define retention and regularly test restores. Database roles, secret material and TLS keys require separate protected recovery plans.

For an upgrade, prepare/test the new image before taking the application offline. Keep the PostgreSQL major/digest unchanged during an application release. Record the old image and backup identifier. Stop the API gracefully, take a final backup with writes/scheduler stopped, update **only** the API image in the protected `.env`, and start the API:

```sh
docker compose --env-file .env -f compose.production.yaml stop api
sh scripts/backup-db.sh "$PWD/.env" "$PWD/backups"
# Edit API_IMAGE in .env to the verified new tag/digest; unset API_IMAGE if exported earlier.
unset API_IMAGE
docker compose --env-file .env -f compose.production.yaml up -d --wait --wait-timeout 180 --no-deps api
curl --fail --silent --show-error http://127.0.0.1:8080/actuator/health/readiness
```

Flyway applies the next versioned migrations before JPA validation/application readiness. V1–V11 are preserved; V12 adds inventory retry receipts and V13 adds a zero-default metadata edit revision without rewriting stock/history. Checksum mismatches fail startup. There is no automatic clean, `ddl-auto=create/update/create-drop`, automatic baseline or automatic repair. Fix the release/migration deliberately; never edit applied migration files to make deployment pass. Tests cover clean installs and each V1–V12 baseline upgraded to V13. A migration failure is not a reason to delete the database.

Graceful shutdown gives each Spring shutdown phase 30 seconds and scheduled tasks up to 20 seconds to finish. Compose gives the API 75 seconds before force-killing it; the JVM receives SIGTERM directly. Actual completion still depends on workload and external failures. Healthchecks report unhealthy; Compose does not automatically restart an unhealthy-but-running container, and its restart policy is not an alerting system. This single-instance stop/start procedure has an availability gap; route a maintenance response at the proxy during upgrades if needed. [Spring Boot graceful shutdown](https://docs.spring.io/spring-boot/3.5/reference/web/graceful-shutdown.html) describes the server lifecycle.

**Application rollback:** only switch `.env` back to the previous retained image and recreate the API if the current schema is compatible with that older application. Rolling back an image does not undo Flyway migrations. Prefer a tested forward-fix migration for schema changes; no automatic down-migration is provided.

**Database recovery rehearsal:** restore a backup into a **new isolated project/volume**, never over the running production database. Copy the protected configuration to an ignored `.env.restore`, change DB credentials/names as appropriate, choose another host API port (for example 8081), disable bootstrap and expiration, and select the compatible API image. Use project `oma-restore`, not `order-management-prod`:

```sh
chmod 600 .env.restore
docker compose --env-file .env.restore -f compose.production.yaml -p oma-restore up -d --wait postgres
docker compose --env-file .env.restore -f compose.production.yaml -p oma-restore exec -T postgres \
  sh -c 'exec pg_restore --exit-on-error --no-owner --no-acl --role "$APP_DB_USER" --username "$POSTGRES_USER" --dbname "$POSTGRES_DB"' \
  < /PROTECTED_BACKUP_PATH/release.dump
docker compose --env-file .env.restore -f compose.production.yaml -p oma-restore up -d --wait --wait-timeout 180 api
```

The restored objects belong to the new application role; Flyway validates the restored history. Check row counts, stock/status histories, ownership and readiness before any deliberate traffic cutover. Stop the failed production API and update the proxy only after recovery is approved and verified. Restoring an older snapshot loses changes after that snapshot; recovery time/data-loss objectives are operator decisions. `pg_dump` here omits role ownership/ACL restoration, and this simple workflow does not implement WAL archiving/PITR or a PostgreSQL major-version upgrade.

## Post-deployment smoke checklist

- [ ] Both services healthy; API runs as UID 10001 with read-only root, DB has no host port and API binds loopback only.
- [ ] Readiness and liveness return 200 internally; root/probes reveal no database/component details. An unhealthy DB causes readiness to fail without making liveness depend on DB.
- [ ] Flyway is at the expected version (currently V18), validates checksums and preserves pre-release rows; no test accounts/demo products were seeded.
- [ ] HTTPS has a trusted, correctly named, renewable certificate; HTTP redirects, backend ports are inaccessible externally and Swagger/Actuator are blocked by Nginx.
- [ ] Anonymous protected requests return 401; CUSTOMER cannot manage inventory/read another owner's order; ADMIN login works and bootstrap is now disabled/cleared.
- [ ] With operator-approved disposable data, create an order, retry its idempotency key and verify one order/deduction; confirm/ship/deliver and inspect histories. Use an Idempotency-Key for restock/adjustment retries; unkeyed calls can apply stock changes again.
- [ ] Response correlation ID can be found in application logs; logs contain no passwords/JWT/body. Inspect JVM/HTTP/pool metrics internally as ADMIN.
- [ ] Replacing containers preserves DB data; a recent encrypted off-host backup exists and an isolated restore has been tested; previous image and recovery instructions are available.
- [ ] Graceful stop completes within the configured window, and restart alerts/renewal/backup schedules have an assigned operator.

[smoke-production.sh](scripts/smoke-production.sh) covers the container/configuration subset using generated secrets and a disposable `oma-smoke-*` project: fresh/repeated Flyway, role privileges, endpoint exposure, graceful stop, persistence and dump/restore. It never accepts a production project/env file and removes only its own test volume. It does not contact a real domain, verify real certificate renewal/firewalls, simulate production load or execute the authenticated business demo.


## Full website deployment (API + static React UI)

Use `compose.website.yaml` **instead of** the API-only file above. It starts private PostgreSQL/API services and a non-root static Nginx container bound only to `127.0.0.1:3000`. It has independent `technest_website_db` and `technest_website_images` volumes; never accidentally switch project names against an existing installation. No public deployment has been performed by this project.

1. Complete the dependency/advisory review in [SECURITY_REVIEW.md](SECURITY_REVIEW.md) before exposing this application to the internet. Build/test a reviewed checkout and retain both API and frontend images.
2. Create a protected `.env.website` using the secure Python initializer above with its output filename changed to `.env.website`. Add `WEB_PORT=3000`, `BROWSER_COOKIE_SECURE=true`, `SHOP_SHIPPING_FEE=30000` and an immutable `WEB_IMAGE` tag matching the API release. Supply one-time ADMIN credentials in the protected file, never as a command-line password.
3. Set image tags in the protected file and build them: `docker compose -f compose.website.yaml --env-file .env.website build`. Run `config --quiet`, then `up -d --wait --wait-timeout 240` with the same options. Verify the site through loopback. Keep expiration disabled during review/import of old unconfirmed orders if appropriate.
4. Install [technest.conf](deploy/nginx/technest.conf) as the host Nginx include, replacing all domain/certificate placeholders. It proxies the **whole origin** to port 3000 and permits 6 MB requests for image uploads. The API-only 64 KB proxy configuration is unsuitable for this website. Run `nginx -t`, reload and verify trusted HTTPS before using browser login with Secure cookies. Never enable permissive CORS to work around a proxy mistake.
5. Verify ADMIN login, disable/clear bootstrap credentials and recreate the API. CUSTOMER registration must still be unable to select ADMIN. Test refresh, CSRF, owned checkout, cancellation, fulfillment, separate COD collection and private images. Restart/recreate all services and verify orders and uploaded images persist.

The container Nginx throttles login/registration only. Behind a host proxy its TCP peer may be shared by all visitors, so this is a shared allowance, not reliable end-user per-IP enforcement. A larger real deployment needs deliberately trusted real-IP configuration and verified abuse limits. The host example does not trust arbitrary client forwarding headers. No TLS certificate, renewal, host firewall or public-domain behavior has been verified here.

### Consistent website backup

Stop the web/API writers during a coordinated DB + image backup; the database stays running. Run as the trusted operator from the repository root with `API_IMAGE` set to the verified runtime tag (no secrets in the variable). These are Linux shell commands; `dc` always targets the same standalone project:

```sh
dc() { docker compose -f compose.website.yaml --env-file .env.website -p technest "$@"; }
umask 077
mkdir -p backups
chmod 700 backups
stamp=$(date -u +%Y%m%dT%H%M%SZ)
dc stop web api
dc exec -T postgres sh -c 'exec pg_dump --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --format=custom --no-owner --no-acl' > "backups/$stamp.dump"
api_container=$(dc ps --all -q api)
docker run --rm --network none --read-only --volumes-from "$api_container:ro" --entrypoint tar "$API_IMAGE" -C /app/uploads -cf - . > "backups/$stamp-images.tar"
# Continue only after both commands succeeded; record the matching image IDs and archive checksums.
dc up -d --wait --wait-timeout 240
```

Protect/encrypt and copy **both** matching archives off-host. These archives are sensitive even though Git ignores `backups/`. Keep secrets/TLS recovery material separately. The API-only `backup-db.sh` selects `compose.production.yaml`; do not use its defaults for the website stack.

Rehearse recovery into a **new isolated project and volumes**, using the same DB role name and compatible images, bootstrap/expiration disabled, another loopback port and a protected recovery env file. Start only PostgreSQL, use `pg_restore --exit-on-error --no-owner --no-acl --role "$APP_DB_USER"` as the DB administrator, then `compose create api` to create the image volume without starting application writers. Mount that stopped API container's volumes in a one-off helper using the same API image and extract the matching tar into `/app/uploads`; retain UID/GID 10001 ownership. Start API/web only after both restores succeed. Check rows, image reads, stock/history reconciliation and ownership before any traffic cutover. Do not restore over the running production DB.

### Migration and rollback warning

V14 removes the old Product price/stock columns after moving data to default SKUs. An old pre-SKU API image is **incompatible** with the new schema. Take a tested backup and maintenance window before migration. Prefer forward fixes; restoring both DB/images from the matching backup requires explicit recovery and loses later writes. Legacy currency stays NULL until ADMIN confirms SKU VND prices; do not bulk relabel historical orders as VND.
