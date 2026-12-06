# Dependency Security Review

Review date: **6 December 2026**. This is an advisory/version review, not a penetration test or security certification.

## Method and scope

Maven's resolved JSON dependency tree was queried against the public [OSV batch API](https://google.github.io/osv.dev/post-v1-querybatch/), including compile/runtime and test dependencies. Package/version coordinates were sent; no application data, credentials or source code were submitted. Before changes, 138 distinct package/version pairs produced 26 non-withdrawn advisory matches. After the maintenance overrides below, 141 pairs produced **three remaining matches**, all for Spring Framework 6.2.19.

The follow-up audit intentionally exits nonzero because findings remain. Local evidence is `.cache/osv-audit-before.json`, `.cache/osv-audit.json` and `.cache/osv-audit-after.log`, excluded from Git. Results are a dated database snapshot: absence of an advisory does not prove a library safe. Maven plugins, Docker operating-system packages, source-level defects and unknown vulnerabilities were not covered by this scan.

## Compatible maintenance updates

| Dependency family | Previous | Selected |
| --- | --- | --- |
| Jackson BOM | 2.21.4 | 2.21.9 |
| Tomcat | 10.1.55 | 10.1.62 |
| PostgreSQL JDBC | 42.7.11 | 42.7.15 |
| Commons Lang | 3.17.0 | 3.22.0 |
| Log4j bridge/API family | 2.24.3 | 2.26.1 |
| Commons Compress, through Testcontainers/docker-java | 1.24.0 | 1.28.0 |

Versions were checked against [Maven Central](https://repo.maven.apache.org/maven2/) and OSV before selection. Spring Boot remains 3.5.16; its supported BOM override properties keep related Jackson/Tomcat/Log4j artifacts aligned. Commons Compress uses explicit dependency management. These overrides need regression testing and review when changing Boot; they do not extend the framework's support lifecycle. Test-only archive vulnerabilities were not presented as publicly reachable application endpoints.

## Remaining Spring findings

| Advisory | Vendor prerequisite | Current application assessment |
| --- | --- | --- |
| [CVE-2026-47884: XsltView](https://spring.io/security/cve-2026-47884/) / GHSA-pc63-qcmh-9cmg | XsltView rendering with a catch-all mapping and implicit view name | No XsltView, view-name controller or server-rendered view flow is implemented. |
| [CVE-2026-47890: SSE fragments](https://spring.io/security/cve-2026-47890/) / GHSA-j9f9-w8pj-32f8 | Server-Sent Events carrying view fragments with attacker-controlled data | No SSE emitter or fragment-rendering flow is implemented. |
| [CVE-2026-59281: EscapedErrors](https://spring.io/security/cve-2026-59281/) / GHSA-549f-4rpc-3rw9 | HTML-escaped binding errors rendered using the affected accessors | The advice builds JSON ApiError DTOs; it does not configure EscapedErrors or render HTML errors. |

These are **affected dependency versions**, with no matching application usage found in this source review; that is not a proof that every transitive execution path is unreachable. OSV/GitHub severity labels differ from the vendor's labels for some records. Both facts matter; do not equate a scanner's CRITICAL label with a demonstrated exploit in this API.

The vendor lists Framework **6.2.20 as enterprise-only** and **7.0.9 as an OSS fix** for these records. Maven Central's 3.5 parent line ends at 3.5.16 at review time. Do not mix Framework 7 into Boot 3, invent a publicly available 6.2 patch, or silently suppress these advisories. A supported Boot/framework major upgrade is a separate compatibility task before treating this as an internet-facing service; no paid subscription or major migration was initiated here.

## Ongoing checks

- Dependabot proposes Maven, Docker and Actions updates weekly.
- The PR dependency-review job rejects newly introduced high/critical advisories. It is an incremental check, not a clean bill of health for existing dependencies.
- Keep credentials and JWTs out of Git and logs. Proxy authentication throttling is basic per-IP protection, not complete abuse prevention.
- Repeat advisory checks and image/OS scans before deployment, review applicability explicitly, and record unresolved risk. Do not describe this repository as having zero CVEs.
