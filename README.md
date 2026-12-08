# TechNest — Order Management & Storefront

A personal portfolio project for Fresher Java Backend / Software Developer roles: a bilingual technology-accessories store backed by a transactional Spring Boot monolith. Customers choose product variants, manage a cart and delivery addresses, place COD orders and track fulfillment. Administrators manage the catalog, stock, orders and recorded cash collection.

This repository extends the original API rather than replacing it. The [API-only release](https://github.com/22127433/order-management-api/releases/tag/portfolio-2026-12-06) is historical; its 871-test result is **not** the verification result for this expansion. Current evidence and remaining checks are recorded in [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md).

**Deployment status: portfolio/local demo; not production-ready.** Dependency remediation and a new security/deployment review are required before public exposure. [SECURITY_REVIEW.md](SECURITY_REVIEW.md) distinguishes scanner snapshots, additional vendor advisories, source applicability and the untested Boot upgrade plan.

## Tech stack

| Area | Implementation |
| --- | --- |
| Backend | Java 21, Spring Boot 3.5.16, Spring MVC, Jakarta Validation |
| Persistence | PostgreSQL 17, JPA/Hibernate, Spring JDBC projections, Flyway V1–V18 |
| Security | Spring Security, Nimbus JWT access tokens, BCrypt, hashed opaque refresh tokens |
| Frontend | React, TypeScript, Vite, React Router, TanStack Query, react-i18next, CSS |
| Tests | JUnit 5, Mockito, MockMvc, PostgreSQL Testcontainers; Vitest, Testing Library, Playwright |
| Tooling | Maven Wrapper, npm lockfile, Docker Compose, Nginx, GitHub Actions |

No Lombok, microservices, Redis, Kafka, Kubernetes, payment gateway or carrier integration.

## Architecture

```mermaid
flowchart LR
    Browser[React: customer + admin] --> Nginx[Nginx: static UI + same-origin API proxy]
    Nginx --> Security[Spring Security]
    Security --> Controller[Controller / validated DTO]
    Controller --> Service[Service / ownership / transactions]
    Service --> Repository[JPA repositories / JDBC projections]
    Repository --> DB[(PostgreSQL)]
    Service --> Images[(Persistent image volume)]
```

Backend packages are organized by feature under `src/main/java/com/example/ordermanagement/`. Frontend routes/layouts live in `frontend/src/App.tsx`, with focused page components under `pages/`, `pages/customer/` and `pages/admin/`; `main.tsx` only starts providers. Constructor injection and DTO responses are used throughout; `open-in-view=false`. There is one backend deployment and one database, with a separately built static UI. See [repository organization decisions](REPOSITORY_REVIEW.md).

## Main features

- Public catalog: Vietnamese/English content with Vietnamese fallback, categories, search, price/stock filters and database pagination.
- Variants: unique SKUs and option combinations, price/stock per SKU, parent and variant availability. Public storefront reads require an active SKU with an explicitly confirmed VND price.
- ADMIN catalog: translations, category assignment, options/values, variants and validated image uploads.
- Customer account: profile, owned delivery addresses, default address and a persistent revisioned cart. Guest carts are outside the initial scope.
- COD checkout: server-calculated prices and shipping, immutable delivery snapshot, stock deduction, history, cart clearing and durable idempotency receipt in one transaction.
- Orders: owned customer listing/detail/history, ADMIN fulfillment, customer cancellation while CREATED, automatic expiration of unconfirmed orders.
- Inventory: SKU restock, signed adjustment, immutable movement API, retry-safe mutation and read-only reconciliation diagnostics.
- Reporting: existing order/inventory aggregates plus VND-only storefront summary, low-stock SKUs and separate collected/uncollected COD amounts.
- Browser sessions: access JWT in memory, HttpOnly refresh cookie, rotation/reuse revocation, refresh/logout CSRF protection.
- Diagnostics: correlation IDs, commit-aware business logs, sanitized errors, health/readiness and restricted metrics.

## Database design

There are **23 business tables**. Flyway never inserts demo accounts or catalog records.

| Group | Tables |
| --- | --- |
| Identity | app_users, customer_profiles, user_addresses, refresh_tokens |
| Catalog | products, categories, category_translations, product_translations, product_images |
| SKU options | product_options, product_option_values, product_variants, variant_option_values |
| Checkout | carts, cart_items, customer_orders, order_items, order_shipping_addresses, cod_payments |
| Journals/retries | stock_movements, order_status_history, order_idempotency, inventory_idempotency |

```mermaid
erDiagram
    APP_USERS ||--o| CUSTOMER_PROFILES : profile
    APP_USERS ||--o{ USER_ADDRESSES : saves
    APP_USERS ||--o{ REFRESH_TOKENS : authenticates
    APP_USERS ||--o| CARTS : owns
    APP_USERS o|--o{ CUSTOMER_ORDERS : owns
    CATEGORIES ||--|{ CATEGORY_TRANSLATIONS : translates
    CATEGORIES o|--o{ PRODUCTS : groups
    PRODUCTS ||--o{ PRODUCT_TRANSLATIONS : translates
    PRODUCTS ||--o{ PRODUCT_IMAGES : illustrates
    PRODUCTS ||--|{ PRODUCT_VARIANTS : offers
    PRODUCTS ||--o{ PRODUCT_OPTIONS : defines
    PRODUCT_OPTIONS ||--o{ PRODUCT_OPTION_VALUES : allows
    PRODUCT_VARIANTS ||--o{ VARIANT_OPTION_VALUES : selects
    PRODUCT_OPTION_VALUES ||--o{ VARIANT_OPTION_VALUES : selected
    CARTS ||--o{ CART_ITEMS : contains
    PRODUCT_VARIANTS ||--o{ CART_ITEMS : references
    CUSTOMER_ORDERS ||--|{ ORDER_ITEMS : contains
    PRODUCT_VARIANTS ||--o{ ORDER_ITEMS : snapshots
    CUSTOMER_ORDERS ||--o| ORDER_SHIPPING_ADDRESSES : snapshots
    CUSTOMER_ORDERS ||--o| COD_PAYMENTS : records
    CUSTOMER_ORDERS ||--o{ ORDER_STATUS_HISTORY : tracks
    PRODUCT_VARIANTS ||--o{ STOCK_MOVEMENTS : journals
    CUSTOMER_ORDERS o|--o{ STOCK_MOVEMENTS : references
    CUSTOMER_ORDERS ||--o{ ORDER_IDEMPOTENCY : retries
    APP_USERS ||--o{ INVENTORY_IDEMPOTENCY : scopes
```

V14 migrates every old Product to one default SKU and links historical items/movements. SKU stock is the single source of truth. Historical monetary values and idempotency receipts are preserved without inferring currency. ADMIN must confirm old catalog prices as whole-number VND before selling through the new storefront. V15 adds images, V16 checkout/customer/COD data, V17 refresh tokens; V18 removes an unused standalone variant-price index. V1–V13 remain unchanged.

## Business rules and engineering trade-offs

```text
CREATED -> CONFIRMED -> SHIPPED -> DELIVERED
    |-> CANCELLED
```

Stock is deducted at creation only. Cancellation from CREATED restores it once; confirmation/shipping/delivery never deduct again. Unconfirmed orders expire after 30 minutes by default. Customers may cancel only their own CREATED orders; other lifecycle actions require ADMIN.

Writers lock an existing Order first, then parent Products in ascending ID order. All SKU stock writers share their parent lock. This deliberately serializes writes to different SKUs of the same Product; it favors a simple, auditable invariant over maximum throughput. Checkout claims the user-scoped unique receipt before locking its Cart, then checks its revision and locks Products before checking current SKU price/stock/availability. PostgreSQL unique constraints arbitrate concurrent keyed retries. Failures roll back the receipt so a retry can proceed. Keys are retained indefinitely; this is not a universal exactly-once guarantee.

`totalAmount` remains item value. Storefront orders additionally snapshot `shippingFee`, `payableAmount` and `currency=VND`. Shipping is a configurable fixed domestic fee (demo default 30,000 VND). Delivery does not automatically record money collection: ADMIN explicitly records COD collection after DELIVERED. Cancellation/expiration voids an uncollected COD record in the same database transaction. No payment has been processed online.

Prices use BigDecimal. New checkout totals, line money and order-list totals are decimal strings on the wire, preserving exact values beyond JavaScript?s safe integer range. The older nested OrderResponse retains its numeric contract; browser screens use the exact fulfillment fields. Fulfillment line names/SKU labels reflect current catalog metadata; historical monetary and address snapshots are immutable.

Prices use BigDecimal. New VND SKU prices are whole numbers. Stock uses checked long arithmetic before assigning an int. Old order price snapshots are never rewritten when catalog prices change.

Profile/address/cart ownership always comes from the authenticated principal. Foreign orders/addresses return 404. UI route guards are convenience only; Spring Security and service checks enforce access. Public registration cannot grant ADMIN. Refresh cookies are HttpOnly/SameSite=Strict, Secure in production. Unsafe cookie authentication endpoints require the XSRF cookie/header pair and reject cross-origin requests. Logout revokes refresh tokens; existing access JWTs can remain valid until expiry.

Browser login, refresh and logout share an exclusive, same-origin [Web Lock](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API). A waiting tab sends its refresh only after the preceding operation completes, using the newly rotated HttpOnly cookie. Calls within one tab are coalesced; different tabs rotate sequentially and keep separate access JWTs in memory. Tokens are not broadcast or stored in localStorage/sessionStorage. Lock acquisition waits at most 30 seconds; each cookie-auth HTTP request has a 15-second timeout. Closing a tab releases its browser-owned lock.

Browser sign-in requires Web Locks support in a secure context (HTTPS, or localhost for development). Unsupported clients fail closed rather than refresh without coordination. This coordinates cooperating tabs on the same origin, not arbitrary API callers or old frontend versions. A lost response after server-side rotation can still require sign-in again; strict token-reuse revocation remains enabled.

Images are decoded, dimension-limited and re-encoded as PNG; filenames/content types supplied by clients are not trusted. Filesystem and PostgreSQL are not one atomic resource: rollback hooks delete new files, after-commit hooks remove deleted images, and delayed orphan cleanup handles leftovers.

## API overview

Swagger is available in development at [http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html). Production disables Swagger and the website proxy blocks management/docs paths. See [requests.http](requests.http) for executable examples.

| Access | Endpoints |
| --- | --- |
| Public | GET /api/categories, /api/catalog/products, /api/catalog/products/{id}, /api/catalog/images/{id}, /api/shop-config |
| Authentication | POST /api/auth/register, /api/auth/login; browser GET /api/auth/csrf and POST /api/auth/web/login, /refresh, /logout |
| Authenticated account | GET/PUT /api/me; GET/POST /api/me/addresses; PUT/DELETE /api/me/addresses/{id} |
| Authenticated cart | GET /api/cart; POST /api/cart/items; PUT/DELETE /api/cart/items/{variantId} |
| Checkout | POST /api/checkout, mandatory Idempotency-Key; 201 first creation, 200 stored replay |
| Owner or ADMIN | GET /api/orders, /api/orders/{id}, /status-history, /fulfillment; POST /api/orders/{id}/cancel |
| ADMIN orders | POST /api/orders (administrative compatibility orders only), /api/orders/{id}/confirm, /ship, /deliver; POST /api/admin/orders/{id}/cod/collect |
| ADMIN catalog | /api/admin/categories; /api/admin/catalog/products; per-product category, translations, options/values, variants, images |
| ADMIN inventory | GET /api/admin/variants/{id}; POST .../restock, .../adjust-stock; GET .../stock-movements, .../stock-reconciliation |
| ADMIN reporting | GET /api/admin/shop-reports/summary, /low-stock; existing /api/admin/reports/** |

`GET /api/catalog/products` price filtering matches a product when **at least one active, VND-confirmed SKU** satisfies both inclusive bounds on that same SKU. A product with 500,000/800,000 VND variants therefore matches 700,000–900,000, but not the gap 600,000–700,000. Cards still show the full eligible minimum/maximum range, and price sorting still uses the minimum eligible price. `inStock` remains a product-level filter over total eligible SKU stock; it does not require the price-matching SKU itself to have stock. Selecting a SKU determines its actual purchase price and availability, which checkout rechecks.

Existing `/api/products` and `/api/admin/products` remain compatibility endpoints. Product-level stock mutation and legacy metadata/price PUT require a single SKU; use variant endpoints for multiple SKUs. Low-level `POST /api/orders` is **ADMIN only**: it supports explicit variantId items (or the old productId for single-SKU compatibility) and creates administrative orders owned by that ADMIN, without shipping/COD records or an inferred currency. CUSTOMER calls return 403, with or without an Idempotency-Key. All CUSTOMER purchases must use `/api/checkout`, which validates the owned address/cart and atomically records shipping, COD and stock changes. Existing orders remain readable according to ownership. Product DELETE still refuses referenced inventory/order history; deactivate instead.

Example checkout (the address belongs to the current user):

```http
POST /api/checkout
Authorization: Bearer <access-token>
Idempotency-Key: <new-key-per-intended-checkout>
Content-Type: application/json

{"cartRevision":1,"addressId":1,"note":"Call before delivery","paymentMethod":"COD"}
```

Do not reuse a key for a different payload. Retry the identical key/payload after an ambiguous network failure; a successful replay works even after checkout cleared the cart. Reload a stale cart after 409 and start a new intended checkout with a new key.

## Run the complete website on Windows

Prerequisites: Docker Desktop with Linux containers and Docker Compose. Java/Node are needed only for local development and host tests.

```powershell
.\scripts\init-website.ps1
docker compose -f compose.website.yaml --env-file .env.website up -d --build --wait
```

The initializer prompts for your own ADMIN email/password and generates database/JWT secrets in the ignored `.env.website`; it never prints them. Open **http://localhost:3000**. Register a CUSTOMER through the website. ADMIN can create products, configure/confirm their SKU prices, add options/variants, upload images and manage stock. No fake data is inserted on normal startup. To explicitly create three local demo products with two confirmed SKUs each, run `.\scripts\seed-website-demo.ps1`; it prompts for your ADMIN credential and creates separate records on each run. Upload your own photos in ADMIN; the built-in illustration covers products without photos.

After the first successful bootstrap, edit `.env.website`: set `BOOTSTRAP_ADMIN_ENABLED=false` and clear `BOOTSTRAP_ADMIN_PASSWORD`, then recreate API and web:

```powershell
docker compose -f compose.website.yaml --env-file .env.website up -d --force-recreate api web
```

`down` keeps database/image volumes. **Do not use `down -v` for a database you want to keep.** The website Compose file is standalone; do not merge it with other Compose files. It binds only loopback HTTP; use Secure cookies and a trusted HTTPS reverse proxy for a real server.

### Local development

Use JDK 21 and Node 22.17+ (the lockfile is authoritative). Existing API development still works:

```powershell
.\scripts\init-local.ps1
# Set your own POSTGRES_PASSWORD and optional one-time ADMIN credentials in .env.
docker compose up -d --wait postgres
.\scripts\run-local.ps1
# In another terminal:
cd frontend
npm.cmd ci
npm.cmd run dev
```

Open http://localhost:5173. Vite proxies `/api` to localhost:8080; `VITE_API_TARGET` can override the upstream for an isolated instance. Maven alone does not load `.env`. Frontend language preference may be stored locally; access/refresh credentials are never stored in localStorage/sessionStorage.

## Testing

```powershell
.\mvnw.cmd clean test
.\mvnw.cmd clean verify -Pintegration
cd frontend
npm.cmd ci
npm.cmd run format:check
npm.cmd run lint
npm.cmd run build
npm.cmd test
```

PostgreSQL integration tests require Docker. Unit/MockMvc tests cannot prove row locking; PostgreSQL tests cover transactions, concurrent requests, schema upgrades, ownership and receipts. The full integration profile retains its 90% line / 80% branch gate; focused runs skip that gate explicitly and are not coverage evidence.

An isolated browser check builds its own stack and removes only its generated project/volumes:

```powershell
.\scripts\check-website.ps1
```

It generates ephemeral credentials without printing them and uses Playwright for customer checkout/retry, ADMIN fulfillment/COD, authorization, mobile/language and two-tab session recovery. The multi-tab case signs expired JWT fixtures in the Node test process with the isolated stack's generated key, verifies real API 401 responses and sequential successful refreshes, then reloads both tabs together. Never run it with production credentials/keys. Browser traces are disabled to avoid recording tokens/password requests. See [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md) for actual results and limitations.

## Deployment, operations and limits

- See [DEPLOYMENT.md](DEPLOYMENT.md) for Linux deployment, HTTPS, secret handling, database backup and rollback. Back up the image volume as well as PostgreSQL. SKU migration requires a backup/maintenance window; rolling back the old image alone cannot reverse the schema.
- Health/liveness/readiness are sanitized; metrics require ADMIN. Nginx does not expose Actuator or Swagger. Correlation IDs support log lookup; request bodies, passwords and JWTs are not logged.
- [SECURITY_REVIEW.md](SECURITY_REVIEW.md) records the 8 December Maven/npm snapshots and additional official Spring Framework/Security advisories. The scanner's three matches are not the complete advisory inventory; no matching usage found in source is not proof of safety. Public deployment remains blocked pending remediation/review.
- No online payments/refunds, courier tracking, guest cart, wishlist/reviews/coupons, email verification/password reset, object storage, multi-instance file sharing or SSR/SEO optimization.
- A cancellation can return 409 if intervening manual restocks have filled a SKU to its integer storage limit; stock is never silently truncated. An operator must create capacity before retrying cancellation.
- Existing report order counts include legacy orders, while monetary aggregates exclude unknown currencies; interpret their average/count denominators accordingly. Website reports use only VND orders.
- Inventory reconciliation detects certain gaps/balance mismatches, not malicious database-owner tampering. Historical journals are not fabricated/backfilled.
- Refresh reuse deliberately revokes its family. Web Locks coordinate supported same-origin tabs, but lost responses, uncoordinated callers or unsupported browsers can still require sign-in again. There is no immediate access-token revocation.
- No production workload, benchmark, user count, public deployment or universal exactly-once claim is made.

Website implementation questions: [WEBSITE_INTERVIEW_PREP.md](WEBSITE_INTERVIEW_PREP.md). Historical API interview material: [INTERVIEW_PREP.md](INTERVIEW_PREP.md), [INTERVIEW_QA.md](INTERVIEW_QA.md). Optional direct browser debugging: [BROWSER_DEBUGGING.md](BROWSER_DEBUGGING.md). Contributor rules: [AGENTS.md](AGENTS.md). Historical verification documents retain their original dates and apply to their corresponding releases.
