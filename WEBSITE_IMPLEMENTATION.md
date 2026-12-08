# Storefront implementation evidence

This document tracks the website expansion separately from the historical API-only release.

## Catalog and SKU foundation

- V14 moves price/stock to `product_variants`, backfills one default SKU per old Product and preserves order/item/movement references. Historical currency remains unknown.
- V15 introduces image metadata. File upload is implemented in the next step.
- Product-level inventory endpoints remain compatibility operations for single-SKU products; multi-SKU operations must select a variant.
- Public `/api/catalog/products` uses active, VND-confirmed variants; `/api/categories` supports `lang=vi|en`. Existing `/api/products` remains the legacy catalog contract.
- Option combinations and SKU codes are unique; opening and order movements are unique per variant.
- Focused verification: 63 unit tests and 2 PostgreSQL tests passed using Maven Wrapper `verify -Pintegration -Dtest=ProductVariantTest,OrderServiceTest,StockMovementTest -Dit.test=CatalogVariantIT -Dcoverage.skip=true -Ddebug=false` on 2026-12-07. Coverage gate was intentionally skipped for this focused run; full regression verification was pending at this phase; the final verified run is recorded below.

Subsequent sections record actual verification, not planned capabilities or old coverage results.

## Catalog, images and SKU inventory APIs

- Verified image pixels (JPEG/PNG/WebP via ImageIO/TwelveMonkeys) are re-encoded as PNG. Files use generated names outside the application. Rollback cleanup and delayed orphan cleanup address filesystem/DB failure boundaries.
- ADMIN SKU inventory endpoints reuse stock movements and durable inventory receipts; legacy Product operations remain single-SKU compatibility endpoints.
- Focused Maven verification passed 5 unit cases and 4 PostgreSQL cases, including storefront SQL filtering, language fallback and image-file cleanup on transaction rollback. This does not constitute full regression/coverage verification.
- Aggregate ProductResponse stock is now a long; legacy single-SKU test fixtures were updated accordingly.

## Customer account, cart and COD checkout

- V16 adds profiles, owned addresses, revisioned carts, shipping snapshots and COD records. Only storefront checkout marks new orders VND; legacy/direct API orders retain unknown currency.
- Checkout claims its user-scoped receipt before locking the cart. The shared OrderService performs SKU stock deductions; shipping/COD, cart clearing and the receipt use the same transaction.
- CUSTOMER may cancel an owned CREATED order. A database trigger voids uncollected COD in both manual and scheduled cancellation transactions. Delivery and COD collection remain separate.
- Focused Maven verification passed 46 unit cases and 7 PostgreSQL cases, including two concurrent keyed checkouts, injected COD failure rollback, snapshots, authorization, stale carts and SKU adjustment receipts. Full regression/coverage verification was pending at this phase; see the final verified run below.

## Browser authentication

- V17 stores only SHA-256 hashes of random 256-bit opaque refresh tokens. Rotation keeps a fixed 14-day family expiry; used-token replay revokes the family before returning 401. Access JWTs are not immediately revoked by logout.
- Cookie authentication endpoints require a same-origin CSRF header/cookie pair. Refresh cookies are HttpOnly/SameSite=Strict and Secure by default in production; loopback HTTP Compose explicitly disables Secure.
- Clean focused Maven verification passed 3 unit cases and 4 PostgreSQL/security cases (rotation, reuse, expiry without sleeping, logout, missing CSRF, hostile Origin and actual double-submit cookies).
- An IDE compiler had emitted an error stub into target during an earlier incremental run. Verification was repeated with `clean`; a local ignored VS Code setting disables automatic compilation while Maven owns target.

## React customer and ADMIN interfaces

- Added responsive storefront, SKU selection, Vietnamese/English UI, login/register, account/address book, cart, COD checkout and owned order tracking/cancellation.
- ADMIN pages manage products/translations/categories/options/variants/images, stock changes/history/reconciliation, fulfillment/COD and VND report summaries.
- Access JWTs stay in memory. Checkout and inventory retries preserve the original attempted payload/key within the current page. No automatic mutation retries are enabled.
- Actual host checks: ESLint, TypeScript/Vite production build and 4 Testing Library/Vitest cases passed. Browser end-to-end verification and Docker packaging are subsequent checks, not implied by component tests.


## Final packaging and regression fixes

- Added standalone `compose.website.yaml`: PostgreSQL, non-root API and static Nginx UI, same-origin routing, private DB/API, persistent DB/image volumes and sanitized proxy logs. The old database-only/local API flow remains available.
- Added safe Windows initialization, explicit loopback-only demo seeding and an isolated browser/recreation checker. CI now verifies backend/PostgreSQL, both Docker images, frontend formatting/lint/tests/build and the browser workflow.
- Updated README/ERD, HTTP examples, deployment/backup guidance, contributor rules and Vietnamese website interview questions. Historical API-only verification documents are explicitly marked as historical.
- Fixed regression fixtures to use real SKU rows and SKU-targeted fault injection. Migration-specific tests still exercise the historical target versions; comprehensive upgrade tests cover each V1–V13 baseline through V18 without rewriting original migrations.
- Fixed legacy productId order creation to reject a disabled default SKU after locking, not just an inactive parent.
- Fixed stale Vietnamese translations after legacy Product metadata updates, exact large browser totals, default order date-filter round trips and authenticated image retrieval for inactive ADMIN products. Unavailable card images fall back to the built-in illustration.
- Fixed refresh-family lock ordering with a PostgreSQL transaction advisory lock before token row locks. No distributed token service or in-memory idempotency store was introduced.
- Made public shop configuration explicitly public at both the HTTP and method-security layers; checkout and account operations remain protected.

### Database/query decisions

The new schema has 23 business tables and 18 versioned migrations. Parent/SKU foreign keys prevent an item or movement from referencing a variant under the wrong Product. Unique constraints protect SKU codes, combinations, cart SKU lines and receipts. Customer delivery and item monetary values are independent snapshots; catalog names displayed on order lines are current metadata.

Catalog filtering/count/page use SQL projections and LIMIT/OFFSET. Price bounds now use a correlated EXISTS over eligible SKUs, with both bounds on one SKU; the parent min/max aggregation remains unfiltered for display and price sorting. Detail uses batched option/value/variant/image queries rather than one query per SKU. All stock writers retain the parent Product lock, then ascending SKU locks; this deliberately serializes different SKUs under one parent. Parent price aggregation is not a simple range scan on a variant price index. V18 removed that standalone index under the earlier query design; the parent/SKU association index remains useful for correlated lookups. No new index was added for this fix, and the earlier EXPLAIN observations are not a measured performance claim for the revised price predicate. PostgreSQL search/report/reconciliation tests generate historical EXPLAIN ANALYZE artifacts under ignored `target/` on synthetic fixtures, not production throughput benchmarks.

Checkout obtains its user-scoped unique receipt claim before Cart. It verifies the revision, owned address and current SKU prices/availability, then writes order/items/stock/movements/status history/shipping/COD/cart/receipt in one transaction. Stored successful retries are read before the now-empty cart. Failed claims/writes roll back; receipt retention remains indefinite. Product/SKU availability, confirm/cancel/expiration and COD collection are serialized through the existing row-lock strategy.

### Compatibility and deliberate limits

- Existing Product stock and metadata/price operations require a single SKU; multi-SKU catalog/inventory operations select a variant. Public `/api/products` remains the old contract; the new website uses VND-confirmed `/api/catalog/products`.
- Direct low-level order creation remains available to ADMIN only for administrative/API compatibility orders, without shipping/COD records or inferred currency. CUSTOMER must use storefront checkout, which creates VND orders with explicit item value, shipping and payable amount. The former CUSTOMER bypass was closed after the original website release; earlier dated verification describes its corresponding source snapshot.
- New monetary totals/line values are decimal strings for browser precision. The old nested OrderResponse retains numeric money. No old order amount or successful legacy receipt is converted.
- Filesystem and DB are separate resources. Rollback/after-commit cleanup and delayed orphan removal reduce leftovers; operators must back up/restore matching DB and image archives.
- Categories/options are intentionally basic; option structure changes require deactivating confirmed SKUs first. There is no variant deletion that destroys inventory/order history.
- Cancelling after manual restocks have filled the integer stock capacity can return 409; no stock is truncated. Reconciliation is diagnostic and never fabricates missing historical movements.
- Refresh reuse revokes its family. Supported same-origin tabs now serialize cookie-auth operations with Web Locks; ambiguous network failures and uncoordinated callers can still require sign-in again. Logout does not instantly revoke an unexpired access JWT. Password reset/email verification are not implemented.
- Known Spring advisory matches remain documented in SECURITY_REVIEW. Internet-facing production deployment, real certificate renewal/firewall behavior and production capacity have not been verified or claimed.

### Phase commits

| Phase | Commit |
| --- | --- |
| Catalog and SKU migration | `9f724a2` |
| Images and SKU inventory | `28aa74a` |
| Customer, cart and COD checkout | `41f7e5f` |
| Browser refresh/CSRF | `710ed20` |
| Customer and ADMIN React UI | `124f9e4` |
| Packaging, regression verification and documentation | `e4ea3f8` |


## Verified release checks — 2026-12-07

The final clean Maven Wrapper run used Java 21 and real PostgreSQL 17 Testcontainers:

```powershell
.\mvnw.cmd clean verify -Pintegration
```

The local command additionally selected an ignored Maven cache and disabled verbose debug logging; it did not skip tests or relax coverage. It completed **BUILD SUCCESS** at 21:31:07 +07:00. Surefire/Failsafe XML reports contain **903 executions across 52 classes**: 310 unit + 256 MVC/security + 337 PostgreSQL integration, with zero failures/errors/skips. JaCoCo measured **1,594/1,637 lines (97.37%)** and **813/994 branches (81.79%)**, passing the existing 90%/80% gate. Counts and coverage describe this source snapshot, not the historical API-only release or production workload.

PostgreSQL checks include old-baseline migration preservation, real last-unit lock waiting, multi-SKU cancellation, keyed parallel checkout, stale carts, injected rollback across checkout records, owner/role checks, decimal-string money beyond JavaScript safe integers, refresh rotation/reuse/CSRF and image rollback cleanup. Existing lifecycle/expiration/idempotency/reporting regressions were retained.

Frontend host/image checks passed Prettier, ESLint, TypeScript/Vite production build and **7 Vitest/Testing Library cases**. Both Docker images built successfully; the API image build also ran all 566 unit/MVC/security cases. Two Python report-export tests passed. Original V1–V13 migrations are unchanged from the API baseline, and tracked/stageable files contain no actual env files, build/cache/IDE output or private-key/token signatures from the scoped scan. This is a scoped audit, not a guarantee that all possible secrets/CVEs have been ruled out.

Chrome DevTools MCP 1.15.0 was installed locally and registered with Codex, then independently exercised through its official CLI: live DOM, screenshot, network responses and language-switch click on the Docker website. Registration initially required an extension restart; the later native-tool walkthrough below verifies the reloaded session as well as the earlier CLI daemon check. See BROWSER_DEBUGGING.md. Screenshots/profiles/packages remain ignored local artifacts.


### Direct Chrome DevTools MCP walkthrough

After the extension loaded the native `chrome-devtools` tools, an isolated Chrome context exercised the actual Docker website: keyword/price/in-stock filtering, SKU price change (750,000/850,000 VND), CUSTOMER registration and session restoration, address creation, cart, 780,000 VND COD checkout, owned listing and cancellation/history/COD voiding. Mobile emulation at 390 px had no horizontal overflow; switching English loaded English catalog names. No console errors/warnings remained on the authenticated order view. Anonymous refresh 401 responses were expected session-restoration attempts, not hidden as successful auth.

This walkthrough found a stale “waiting for confirmation” banner after cancellation. The UI now shows the post-checkout banner only while CREATED, with an added Playwright regression assertion. The updated Docker frontend was reloaded through native MCP and all checks returned true: cancelled state, hidden waiting banner/cancel button, COD voided and no horizontal overflow. Native MCP was used directly in addition to the earlier official-CLI smoke check. Only generated local accounts/addresses were used; screenshots are ignored artifacts.

An earlier final-check chain was interrupted when Docker Desktop's engine stopped responding during recreation. It was not counted as successful. Docker was restarted and the browser/recreation/explicit-demo-seed checks were repeated successfully before this manual review.

## Final organization and repeatable checks — 2026-12-08

Frontend pages were split into 13 focused files under `pages/`, `pages/customer/` and `pages/admin/`. `App.tsx` owns routes/layouts; `main.tsx` only initializes providers. Java feature packages, Maven coordinates and the GitHub repository name remain stable; TechNest is the website display name. See [REPOSITORY_REVIEW.md](REPOSITORY_REVIEW.md).

After this frontend-only refactor, host checks and the rebuilt Nginx image passed Prettier, ESLint, all 7 Vitest cases and TypeScript/Vite production build. Playwright then passed both browser workflows on the rebuilt PostgreSQL/API/Nginx stack, including the new assertion that cancellation removes the stale post-checkout banner. Container recreation preserved catalog rows, image bytes and ADMIN login with bootstrap disabled. The explicit demo seed created three additional products with six confirmed SKUs; the check removed only its generated test project afterward.

Native Chrome DevTools MCP also opened this rebuilt UI in a separate context: 390px mobile layout had no horizontal overflow, an anonymous ADMIN route redirected to login, and the language switch changed the login form to English. This supplements the earlier full native-MCP checkout/cancellation walkthrough; it is not a claim that a DOM check proves database concurrency.

The same final-check chain successfully ran fresh/populated legacy HTTP demos and local Swagger, production Compose smoke (non-root/read-only API, private DB, Flyway V18, graceful stop, persistence and backup/restore), and the authentication proxy rate-limit smoke. The Windows demo helper was corrected to judge Docker by exit code instead of treating ordinary stderr progress as failure. Docker interruptions before this successful rerun remain failures/interrupted runs, not passes.

No Java, POM or migration changed after the full 903-execution Maven run recorded above. Its backend result therefore applies to this source; it was not rerun merely for page-file moves. Documentation local links and scoped tracked-file checks found no missing linked files, versioned env/build/cache/IDE output, private-key blocks or GitHub/AWS token signatures. This limited scan does not certify absence of every possible secret.

Remote GitHub Actions status must be read from the corresponding pushed commit; local success does not imply that a remote workflow has already completed. At that review, three scanner matches were documented; the later SECURITY_REVIEW follow-up identifies additional vendor records and retains the public-deployment gate. No public hosting, real TLS deployment or production benchmark was performed.

## CUSTOMER checkout authorization hardening — 2026-12-08

Review confirmed that CUSTOMER could previously call `POST /api/orders` directly and bypass checkout address/cart/shipping/COD requirements. That endpoint is now ADMIN only at both the HTTP matcher and `OrderController.create` method. CUSTOMER calls return 403 with or without Idempotency-Key, before order/stock/history/receipt writes. Anonymous callers remain 401. ADMIN can still create administrative compatibility orders and replay their keys; these orders are owned by the ADMIN and explicitly have no shipping/COD records or inferred currency.

CUSTOMER purchases go through `POST /api/checkout`. Its shared transactional `OrderService.create` writer remains usable by checkout; no lifecycle, stock locking, transaction boundary or migration changed. Existing CUSTOMER orders retain their ownership-based read/cancellation behavior. OpenAPI, README, HTTP examples, the Vietnamese interview guide and legacy demo now explain this distinction. The legacy demo uses ADMIN orders and tests CUSTOMER denial; the website demo exercises customer checkout.

New MVC tests cover keyed/unkeyed CUSTOMER denial, no creation-service interactions and the controller's method-security guard. Real-JWT PostgreSQL tests assert 403 with unchanged stock, initial movement count and zero new order/items/history/receipt/shipping/COD rows. Ownership/history fixtures now create new CUSTOMER orders through real HTTP checkout with owned addresses and COD, while a separate legacy fixture verifies old orders remain accessible. Administrative idempotency tests preserve per-user scope, concurrency and retry checks.

Actual local verification:

- Maven Wrapper `clean verify -Pintegration` completed BUILD SUCCESS at 14:45:46 +07:00: **569 unit/MVC/security + 339 PostgreSQL integration = 908 executions**, zero failures/errors/skips. JaCoCo **97.43% line / 81.79% branch** passed the unchanged 90%/80% gate.
- A focused SecurityControllerTest/ApiDocumentationIT follow-up passed after updating the OpenAPI permission matrix. Coverage was explicitly skipped for this focused rerun; coverage evidence is the full gated run above.
- Frontend Prettier and ESLint passed. The rebuilt API image reran all 569 unit/MVC/security cases successfully.
- Fresh/populated legacy HTTP demos passed, including CUSTOMER 403 checks, ADMIN creation/replay, persistence with bootstrap disabled and local Swagger.
- Both Playwright workflows passed against the rebuilt API, including keyed/unkeyed CUSTOMER bypass attempts followed by successful address/cart/COD checkout, durable retry, cancellation, fulfillment/collection and mobile/language behavior. Container recreation, image/account persistence and explicit demo seeding passed; only generated test resources were removed.

Remote GitHub Actions results apply to the exact pushed commit/run, independently of these local results. Scoped tracked-file checks found no forbidden env/build/cache/IDE artifacts or private-key/GitHub/AWS token signatures; this is not a comprehensive secret or vulnerability audit.

## SKU price-range filtering correction — 2026-12-08

Storefront price bounds now use a correlated EXISTS on eligible variants, with both inclusive bounds applied to the same SKU. A 500,000/800,000 VND product matches 700,000–900,000, while the gap 600,000–700,000 matches neither SKU. Cards retain their full eligible min/max range; sorting still uses the minimum eligible price. The existing product-level inStock contract is unchanged. Public visibility still requires active Products/categories and active, VND-confirmed SKUs; unbounded ADMIN searches retain unconfirmed drafts.

COUNT and paged projection queries share the predicate, so filtering happens before LIMIT/OFFSET without duplicating Products when multiple SKUs match. No migration or new index was added. Existing Product/SKU association indexes support correlated lookups; no new EXPLAIN measurement or performance improvement is claimed for this correction. README, OpenAPI, HTTP examples and the interview guide describe the behavior.

Actual local verification: Maven Wrapper `clean verify -Pintegration` completed BUILD SUCCESS at **15:38:20 +07:00**, with **569 unit/MVC/security + 353 PostgreSQL integration = 922 executions**, zero failures/errors/skips. JaCoCo **97.50% line / 81.99% branch** passed the unchanged 90%/80% gate. The 13 new PostgreSQL cases cover differing SKU prices, inclusive/open bounds, a gap with no matching SKU, hidden/unconfirmed SKUs, count/page/sort/empty results, category/keyword visibility, ADMIN drafts and the existing stock-filter contract. An additional integration case checks the generated OpenAPI description.

An initial full run passed its assertions/build but reported a fork-JVM shutdown warning. Its thread dump showed cached Spring test contexts keeping Hikari pools alive after their class-owned PostgreSQL containers stopped. The shared integration base now closes its context after each class. The full rerun above completed with all 20 Spring pools closed and no fork shutdown warning or ERROR-level log lines. This changes test resource lifecycle only; application transaction/locking rules remain unchanged.

No additional local Docker website rebuild or browser walkthrough was performed for this SQL-only correction. Remote GitHub Actions results must be checked on the exact pushed commit independently of these local Maven results.

## Cross-tab browser session coordination — 2026-12-08

Frontend refresh, browser login and logout now share an exclusive same-origin Web Lock. Acquisition happens before CSRF initialization and cookie-auth fetches. A waiting tab therefore uses the browser's newly rotated HttpOnly cookie after the prior operation finishes. The existing in-tab refresh promise still coalesces callers. Cross-tab refreshes are serialized rather than collapsed into one response: each tab receives its own in-memory JWT. No token BroadcastChannel or persistent credential storage was introduced; backend token-family locks, strict reuse revocation, CSRF and expiry rules are unchanged.

The lock wait is bounded at 30 seconds; individual cookie-auth HTTP requests have 15-second timeouts. Web Locks require a supported browser in HTTPS/localhost. Missing support or a failed lock does not fall back to an unsafe refresh. Closing a tab releases its browser-owned lock. Ambiguous network failures after server-side rotation and callers that bypass this frontend can still require sign-in again; this is not a general exactly-once refresh protocol or immediate JWT revocation.

Actual local checks:

- All **16 Vitest cases** passed, including 9 new cases for in-tab coalescing, separate tab-module serialization/latest-cookie use, failed-operation recovery, protected-request retry, rejected refresh, unsupported browsers, lock timeout, login/logout coordination and failed CSRF initialization.
- ESLint, TypeScript/Vite production build and Prettier passed, including a follow-up after adding the signed-JWT positive control.
- Docker built the API successfully with **569 unit/MVC/security executions**, zero failures/errors/skips. The frontend image reran all 16 Vitest cases and its format/lint/build checks successfully.
- **All 3 Playwright tests passed (30.5 seconds)** against isolated real PostgreSQL/API/Nginx. The new case signs JWT fixtures only in the Node test process using the generated isolated stack key; a valid-time positive control returns 200 and the expired fixture returns real API 401. Two browser tabs then send expired JWT requests together, both recover via 200 refreshes with maximum concurrency one and distinct successive cookies, and both restore sessions after simultaneous reload. Existing checkout/retry, fulfillment/COD, ownership and mobile/language workflows also passed.
- Container recreation preserved catalog rows/images and login with bootstrap disabled; explicit demo seeding passed. Native Chrome DevTools MCP separately registered a generated test account, opened a second tab in the same isolated context, reloaded both, and observed refresh 200, signed-in UI, no alert and no credential-like storage keys in either tab. It supplements the deterministic expired-JWT Playwright case rather than claiming that DOM inspection proves backend locking.

No backend source, schema or migration changed in this fix. The preceding full 922-execution backend result remains recorded above; it was not rerun locally solely for TypeScript changes. Full remote verification must be read from this fix's pushed GitHub Actions run.

## Dependency advisory follow-up — 2026-12-08

The limited security review now distinguishes scanner matches from official vendor advisories and source applicability. Maven dependency resolution confirmed Boot 3.5.16 / Framework 6.2.19 / Security 6.5.11. A fresh OSV query of 147 resolved Maven package/version pairs still returned the same three historical findings and intentionally exited 1. Manual vendor checks identified additional November advisories not returned by that batch result; those three matches are not a complete inventory. npm audit returned zero findings in its current registry snapshot, not a browser-security certification.

SECURITY_REVIEW records the DataBinder/SpEL prerequisites, selected adjacent Framework/Security advisories, source evidence and limits, public Central/BOM availability and a separate untested Boot 4 migration plan. README/runbook explicitly retain the public-deployment gate; older documents qualify the historical scanner count. Frontend npm was added to the existing weekly Dependabot configuration. Runtime code, POM/dependency versions and migrations were not changed.

Actual checks for this documentation/configuration update: Maven dependency:tree completed BUILD SUCCESS; this was dependency resolution, not a fresh compile/test run. OSV exited nonzero with known findings. No CVE exploit tests, container/JDK/OS scan, pentest, upgraded dependency build or public deployment was performed. Prior business/browser test results remain dated evidence, not proof of non-exploitability; remote CI status must be read from this update's exact commit.
