# Dependency Security Review

Review date: **8 December 2026**, against application revision `120e892`. This is a limited dependency/advisory and source-usage review, not a penetration test, complete vulnerability inventory or security certification. **Public deployment remains blocked pending dependency remediation and a new deployment review. Do not market this portfolio as production-ready.**

## Method and scope

On 6 December, the resolved Maven graph was queried against the public [OSV batch API](https://google.github.io/osv.dev/post-v1-querybatch/), including compile/runtime and test dependencies. Before the maintenance overrides below, 138 package/version pairs produced 26 non-withdrawn matches; afterward, 141 pairs produced three. Those are historical scanner results, **not a count of all advisories affecting the project**.

The 8 December rerun resolved **147 package/version pairs** and still returned the same three matches at **09:17:20 UTC**. It exited **1 because findings remain**, not because dependency resolution failed. Only public package coordinates were sent; no credentials, application data or source were submitted. Ignored local evidence: `target/dependency-tree.json`, `.cache/osv-audit-2026-12-08.json` and its log. The original historical evidence remains separate.

Manual checks against [Spring's advisory pages](https://spring.io/security/) found additional affected version ranges missing from that batch result, including the two advisories raised in review. The selected records below were read individually; the vendor RSS response contained only 50 items and was not treated as a complete archive. No claim is made that the tables cover every advisory.

Frontend `npm audit --json` returned **0 findings** on 8 December (including development dependencies; npm metadata counted 273 dependencies). This is a registry snapshot, not proof of safe browser code. Maven plugins, container/JDK/OS packages, Docker/npm supply-chain integrity, unknown vulnerabilities and a full runtime/transitive reachability analysis were **not** audited. Container image vulnerability scanning and independent security testing remain deployment prerequisites.

Maven resolution used `./mvnw -B -ntp dependency:tree -DoutputType=json -DoutputFile=target/dependency-tree.json` (`.\mvnw.cmd` on Windows). It completed BUILD SUCCESS. A recursive walk of the resolved application/test graph supplied exact Maven coordinates to OSV, with full non-withdrawn records fetched for returned matches. Repeating only this scanner check will not reproduce the vendor/source review or establish deployment readiness.

## Resolved baseline

| Family | Actual version / observation |
| --- | --- |
| Spring Boot parent | 3.5.16 |
| Spring Framework modules | 6.2.19, including web, webmvc, core, expression and test |
| Spring Security modules | 6.5.11 |
| Web stack | Servlet Spring MVC/Tomcat; no resolved spring-webflux, spring-websocket or spring-messaging module |
| OpenAPI | springdoc WebMVC UI 2.10.0 |

Version overlap is separate from an exploitable application path. A family-level advisory can concern a module/feature absent from this graph. Conversely, not finding an explicit class name in source does not prove that every framework-managed path is unreachable.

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

## Historical OSV matches, checked against the vendor again

| Advisory / vendor severity | Vendor prerequisite | Current application assessment |
| --- | --- | --- |
| [CVE-2026-47884](https://spring.io/security/cve-2026-47884/) — Medium / GHSA-pc63-qcmh-9cmg | XsltView rendering with a catch-all mapping and implicit view name | No XsltView, view-name controller or server-rendered view flow found. |
| [CVE-2026-47890](https://spring.io/security/cve-2026-47890/) — Low / GHSA-j9f9-w8pj-32f8 | SSE carrying view fragments with attacker-controlled data | No SSE emitter or fragment-rendering flow found. |
| [CVE-2026-59281](https://spring.io/security/cve-2026-59281/) — Medium / GHSA-549f-4rpc-3rw9 | HTML-escaped binding errors rendered using affected accessors | Advice builds JSON ApiError DTOs; no EscapedErrors/HTML-error rendering found. Calling getFieldErrors alone does not establish this prerequisite. |

All three include Framework 6.2.19 in their affected ranges. OSV/GitHub labels both webmvc findings CRITICAL and the web finding MODERATE; the table deliberately identifies the vendor's severity instead. Neither label demonstrates an exploit against this application.

## Additional vendor advisories published 19 November 2026

Each Framework record in this table includes **6.2.0–6.2.20**, so 6.2.19 overlaps. The assessment is **no matching application prerequisite found**, not a patched dependency, scanner suppression or proof of non-exploitability.

| Advisory / vendor severity | Required usage and current source assessment |
| --- | --- |
| [CVE-2026-59374](https://spring.io/security/cve-2026-59374/) — High | Binding untrusted parameters with particular restrictive allowedFields/disallowedFields rules on nested/indexed properties. No custom binder, InitBinder or these field rules found. JSON DTO validation alone would not fix the binder defect if this pattern were introduced. |
| [CVE-2026-59430](https://spring.io/security/cve-2026-59430/) — Medium | User-controlled SpEL evaluated in SimpleEvaluationContext using reflective/default conversions. No such context, expression parser or user-provided expression input found. Constant role expressions/property placeholders are not that data flow. |
| [CVE-2026-59431](https://spring.io/security/cve-2026-59431/) — Medium | Untrusted SpEL collection selection bypassing an operation budget. No untrusted expression evaluation found. |
| [CVE-2026-59429](https://spring.io/security/cve-2026-59429/) — Low | A backtracking-prone regex in a PathPattern variable. Mappings use ordinary placeholders such as {id}; no regex path variable/direct parser configuration found. |
| [CVE-2026-59389](https://spring.io/security/cve-2026-59389/) — Medium | WebFlux checks and forwards multipart to another service. This project uses MVC MultipartFile image processing and local storage; no WebFlux multipart relay found. |
| [CVE-2026-59390](https://spring.io/security/cve-2026-59390/) — Medium | Direct WebSocketHttpRequestHandler configuration without origin validation. No WebSocket module/configuration found. |
| [CVE-2026-59391](https://spring.io/security/cve-2026-59391/) — Medium | External STOMP relay relying on message authorization. No STOMP broker or messaging module found. |
| [CVE-2026-59392](https://spring.io/security/cve-2026-59392/) — Medium | User-targeted STOMP messages over SockJS. No SockJS/STOMP support found. |
| [CVE-2026-59393](https://spring.io/security/cve-2026-59393/) — Medium | WebFlux XML decoding with Aalto. No WebFlux decoding flow found. |
| [CVE-2026-59394](https://spring.io/security/cve-2026-59394/) — Medium | UrlHandlerFilter redirects that strip trailing slashes. No such filter registration found. |
| [CVE-2026-59398](https://spring.io/security/cve-2026-59398/) — Medium | Parameter-based content negotiation, with unrestricted extension resolution in MVC. No enabling property or WebMvcConfigurer/content-negotiation customization found. Review the effective configuration again if deployment overrides enable this. |

Spring Security was also checked separately from Framework:

| Advisory / vendor severity | Version comparison and current assessment |
| --- | --- |
| [CVE-2026-59273](https://spring.io/security/cve-2026-59273/) — Medium | 6.5.11 is within 6.5.0–6.5.12. No ELRequestMatcher or binding of user input into matcher objects found; request/role rules are defined in source. |
| [CVE-2026-59329](https://spring.io/security/cve-2026-59329/) — Low | 6.5.11 overlaps. The application uses blocking DaoAuthenticationProvider, not a reactive user-details authentication manager. This is not a general timing-attack certification. |
| [CVE-2026-59331](https://spring.io/security/cve-2026-59331/) — High | 6.5.11 overlaps. No RSocket module, endpoint or authentication payload converter found. HTTP Basic being disabled alone would not establish safety for an RSocket application. |
| [CVE-2026-59333](https://spring.io/security/cve-2026-59333/) — High | Vendor range is 7.1.0–7.1.2, **not this 6.5.11 baseline**. No IP-based Spring matcher policy found either. Reassess it when evaluating a Security 7.1 upgrade. |

## Source evidence and limits of applicability review

- [ProductController](src/main/java/com/example/ordermanagement/product/ProductController.java), [CatalogController](src/main/java/com/example/ordermanagement/product/CatalogController.java) and other controllers accept explicit query/path parameters and JSON DTOs. No custom binder/field restrictions were found across src/main; Spring can still use binding internally. Absence of ModelAttribute alone is not the assessment.
- [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java), service role annotations and [JwtConfig](src/main/java/com/example/ordermanagement/security/JwtConfig.java) define fixed authorization expressions and blocking authentication. No path from request data into an expression parser, SimpleEvaluationContext or ELRequestMatcher was found. Value annotations read configuration placeholders, not submitted expression strings.
- [GlobalExceptionHandler](src/main/java/com/example/ordermanagement/common/GlobalExceptionHandler.java) converts validation errors into JSON; [ui.tsx](frontend/src/ui.tsx) renders text through React. No EscapedErrors configuration or dangerous HTML insertion found.
- [ProductImageController](src/main/java/com/example/ordermanagement/product/ProductImageController.java) and [ProductImageService](src/main/java/com/example/ordermanagement/product/ProductImageService.java) use servlet uploads and local image processing. The resolved graph and [pom.xml](pom.xml) establish the web stack, not just a filename search.

These are static source/configuration observations. No CVE-specific exploit/reachability tests, bytecode-wide analysis, penetration test or review of arbitrary external deployment overrides was performed. New expression evaluation, binding rules, optional modules or configuration changes invalidate the corresponding assessment and require a new review.

## Remediation and compatible upgrade plan

The earlier three records list 6.2.20 (enterprise) / 7.0.9 (OSS) as fixes; that is **insufficient for the November records**, which list **6.2.21 (enterprise) / 7.0.11 (OSS)**. The Security 6.5 findings above list **6.5.13 as enterprise-only**, or **7.0.9 / 7.1.3 as OSS fixes**. This is per-record guidance, not a universal safe-version guarantee. See each vendor page for its full range and mitigation details.

The [Boot 3.5.16 release announcement](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) identifies it as the last OSS 3.5 release. On 8 December, public Maven Central metadata still ended the [Framework 6.2 line](https://repo.maven.apache.org/maven2/org/springframework/spring-core/maven-metadata.xml) at 6.2.19 and the [Boot 3.5 line](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-parent/maven-metadata.xml) at 3.5.16. No free drop-in patch for these lines was verified. No paid repository/subscription was configured.

Public Boot BOMs inspected as **candidates for a separate migration**, not tested project configurations:

| Boot BOM | Framework / Security managed versions | Springdoc compatibility family |
| --- | --- | --- |
| [4.0.10](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.0.10/spring-boot-dependencies-4.0.10.pom) | 7.0.11 / 7.0.9 | 3.0.x |
| [4.1.3](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.1.3/spring-boot-dependencies-4.1.3.pom) | 7.0.11 / 7.1.3 | 3.1.x–3.2.x |
| [4.2.0](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom) | 7.1.0 / 7.2.0 | 3.2.1 |

Follow the [official migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) and [springdoc compatibility matrix](https://springdoc.org/#what-is-the-compatibility-matrix-of-springdoc-openapi-with-spring-boot). Select a currently supported Boot maintenance line only after checking its complete BOM against current vendor advisories; a numerically newer major is not an automatic security clearance.

1. Keep public deployment blocked. Preserve the baseline and evaluate the Boot upgrade in a separate focused change; do not place Framework 7 or Security 7 under Boot 3, suppress findings, or invent Central-only 6.2 patches.
2. Upgrade Boot's managed dependency families together. Re-evaluate existing Jackson/Tomcat/Log4j overrides; review Jackson 3 serialization, Jakarta/Servlet 6.1, Hibernate and changed Spring test/starter packages. Move springdoc 2.x to the matching 3.x family. Preserve JWT/CSRF/ownership, money serialization and transaction/locking contracts.
3. Run Maven unit/MVC/security and PostgreSQL integration suites with unchanged gates; verify clean and V1–V6/V13 migration upgrades, idempotency/rollback/concurrency and OpenAPI. Run frontend checks, expired-JWT multi-tab Playwright, Docker/persistence/backup/proxy smoke checks. No such upgraded build has been tested in this review.
4. Repeat vendor/manual and automated Maven/npm checks, scan the actual JDK/base/container images, retain dated results and triage findings with evidence. Close or explicitly resolve remaining risks and complete the [deployment smoke checklist](DEPLOYMENT.md) before reconsidering public deployment. Passing business tests or seeing zero scanner findings alone is insufficient.

## Ongoing checks

- Dependabot is configured to propose Maven, frontend npm, Docker and Actions updates weekly; this configuration is not evidence that every scheduled check has already run.
- The PR dependency-review job rejects newly introduced high/critical advisories. It is an incremental check, not a clean bill of health for existing dependencies.
- Keep credentials and JWTs out of Git and logs. Proxy authentication throttling is basic per-IP protection, not complete abuse prevention.
- Repeat advisory checks and image/OS scans before deployment, review applicability explicitly, and record unresolved risk. Do not describe this repository as having zero CVEs.
