# Order Management API

A Java 21 / Spring Boot monolith demonstrating product search, transactional inventory, order lifecycle management, automatic expiration, persistent idempotency, and user-based access control. It is a portfolio project for a Fresher Java Backend role.

[Overview](#project-overview) | [Stack](#tech-stack) | [Features](#features) | [Architecture](#architecture) | [Database](#database-schema-and-relationships) | [Endpoints](#api-endpoints) | [Run](#how-to-run) | [Examples](#example-requests--responses) | [Tests](#testing) | [Decisions](#design-decisions)

## Project Overview

Customers register, log in, browse products, and create/read their own orders. Administrators manage the catalog and inventory, inspect any order, and cancel or advance orders through fulfillment. Administrators may also create orders owned by themselves. Customer cancellation is not exposed: HTTP cancellation and all lifecycle actions require ADMIN. An internal scheduler cancels unconfirmed orders after their configured lifetime.

Prices are read from the database and snapshotted when ordering. Order/items, stock changes, inventory movements, and any idempotency receipt commit or roll back together. The project remains one Spring Boot application and one PostgreSQL database. There is no frontend application, payment/carrier integration, microservice, Redis, Kafka, refresh-token flow, or user/role administration API.

ADMIN reports aggregate delivered-order values and manual inventory changes directly in PostgreSQL. They explicitly use creation-date cohorts and distinguish order value from payment revenue.

[Swagger UI](http://localhost:8080/swagger-ui/index.html) is available after startup. [FINAL_REVIEW.md](FINAL_REVIEW.md) records the 21 November verification; [REVIEW_2026-11-28.md](REVIEW_2026-11-28.md) records the review before status history was added. [INTERVIEW_PREP.md](INTERVIEW_PREP.md) explains the source in Vietnamese. [REVIEW.md](REVIEW.md) is historical and predates the current security/API contract.

### Core business rules

| Area | Rule |
| --- | --- |
| Identity | Registration always creates CUSTOMER. Order owner comes from the authenticated principal, never a request userId. |
| Lifecycle | CREATED -> CONFIRMED -> SHIPPED -> DELIVERED, or CREATED -> CANCELLED. HTTP transitions require ADMIN; the scheduler also cancels expired CREATED orders. Repeated/invalid HTTP transitions return 409. |
| Status history | Creation and successful transitions record old/new status, timestamp, USER actor or SYSTEM attribution, and optional reason in the order transaction. Only the owner or ADMIN can read events. |
| Expiration | Unconfirmed CREATED orders expire after 30 minutes by default. Scheduled cancellation restores stock once and records both histories atomically; fulfillment orders are never auto-cancelled. |
| Inventory | Creation deducts stock once. Only a successful cancellation from CREATED restores it. Fulfillment never deducts again. Stock and movements share a transaction. |
| Pricing | Prices come from locked products and use BigDecimal. Existing order unit prices, subtotals and totals remain snapshots. |
| Availability | Inactive products are hidden from public reads and rejected after locking during new purchases. Existing orders/history remain accessible under their usual permissions. |
| Retries | Order Idempotency-Key is optional, durable and scoped to the user. Successful replays return the original creation snapshot; restock/adjustment have no deduplication. |
| Product editing | PUT replaces metadata only. Stock changes use restock or signed adjustment; sale status uses availability PATCH. DELETE refuses referenced history. |

## Tech Stack

| Area | Technology |
| --- | --- |
| Language / build | Java 21, Maven 3.9.11 via Maven Wrapper |
| Application | Spring Boot 3.5.16, Spring Web / MVC |
| Persistence | Spring Data JPA, Hibernate, Spring JDBC for key arbitration and report aggregates |
| Database / migrations | PostgreSQL 17, Flyway V1-V11 |
| Authentication | Spring Security 6.5.11, OAuth2 Resource Server / JOSE, Nimbus JWT |
| Password storage | Spring BCryptPasswordEncoder, cost 12 |
| Validation | Jakarta Validation and service guards |
| API documentation | OpenAPI 3.0, springdoc-openapi 2.10.0, Swagger UI |
| Observability | SLF4J/Logback, request correlation, Actuator health/probes and ADMIN-only metrics |
| Tests | JUnit 5, Mockito, MockMvc, Spring Security Test, PostgreSQL Testcontainers |
| Local / CI | Docker Compose, GitHub Actions |

Spring Boot manages security/Nimbus dependency versions in [pom.xml](pom.xml). springdoc is pinned using its [Boot 3.5 compatibility matrix](https://springdoc.org/v2/#what-is-the-compatibility-matrix-of-springdoc-openapi-with-spring-boot). JWT parsing, MAC verification, expiry checks, and password hashing use maintained libraries, not custom cryptographic implementations.

## Features

- Product CRUD with protected writes; case-insensitive name search, inclusive price filtering, stock filtering, sorting, and database pagination.
- Active-only public catalog, ADMIN availability changes, and a protected ADMIN catalog for inactive products; stock and history are retained.
- Multi-product ordering, BigDecimal totals, original price snapshots, and stock checks under ascending product-ID write locks.
- CREATED -> CONFIRMED -> SHIPPED -> DELIVERED, or CREATED -> CANCELLED; repeated/invalid transitions return 409.
- Read-only, ownership-scoped order status history with USER/SYSTEM actors, optional lifecycle reasons and database pagination; changes and history commit/roll back together.
- Deduct stock at creation only; cancel restores stock once. Fulfillment does not deduct stock again.
- Configurable automatic expiration of unconfirmed orders using Spring Scheduling, bounded database batches, per-order transactions and deterministic Clock-based tests.
- ADMIN-only order summary, daily delivered-order value, top-selling products, current low-stock products and manual inventory movement totals; database aggregates and bounded DTO responses, without payment/revenue claims.
- Manual restock, signed stock adjustments, and paginated inventory history with opening/order/manual movements.
- Optional persistent Idempotency-Key scoped to the authenticated user, including concurrent retries and rollback recovery.
- CUSTOMER registration, BCrypt password hashes, short-lived JWT login, role authorization, and database ownership checks.
- Explicit operator-only admin bootstrap, structured errors, DTO-only responses, Swagger documentation, and an opt-in local demo.

## Architecture

```mermaid
flowchart LR
    Client[Client] --> Security[Spring Security JWT and role checks]
    Security --> Controller[Controller and validated DTO]
    Controller --> Service[Service: authorization and transaction]
    Service --> Repository[Repository: JPA or JDBC]
    Repository --> DB[(PostgreSQL)]
    Scheduler[Spring Scheduling] --> Expiration[Expiration sweep: scalar batches]
    Expiration --> Worker[Worker: one transaction per order]
    Worker --> Repository
```

Controllers define HTTP contracts. Services enforce method permissions and order ownership as well as business rules. Repositories execute SQL filtering/pagination and pessimistic locks. Constructor injection is used throughout; Lombok is not used. Entities and password hashes are never returned directly. `open-in-view=false` keeps lazy access inside service transactions.

JWT authentication uses Spring Security's bearer-token filter. [JwtConfig](src/main/java/com/example/ordermanagement/security/JwtConfig.java) pins HS256 and validates timestamps, issuer, audience, subject, and role. [SecurityConfig](src/main/java/com/example/ordermanagement/security/SecurityConfig.java) also verifies that the database user still exists and the role still matches the token. This adds a database read per authenticated HTTP request; there is no HTTP session or token cache.

Packages: `auth/` contains user persistence, DTOs, login/registration, and bootstrap; `security/` contains JWT and authorization configuration; `product/`, `order/`, and `inventory/` contain business code; `report/` contains ADMIN read-only aggregates and scalar DTOs; `common/` contains errors and page DTOs; `config/` contains OpenAPI configuration.

## Database Schema and Relationships

```mermaid
erDiagram
    app_users o|--o{ customer_orders : owns
    customer_orders ||--|{ order_items : contains
    products ||--o{ order_items : referenced_by
    products ||--o{ stock_movements : history
    customer_orders o|--o{ stock_movements : reference
    app_users o|--o{ order_idempotency : key_scope
    customer_orders ||--o| order_idempotency : creation_receipt
    customer_orders ||--o{ order_status_history : status_events
    app_users o|--o{ order_status_history : performed_by_USER
```

| Table | Key fields and constraints |
| --- | --- |
| `app_users` | Identity ID, unique normalized email, 60-character BCrypt hash, CUSTOMER/ADMIN role, created_at |
| `products` | Name/description, NUMERIC(19,2) price, nonnegative INTEGER stock, NOT NULL active BOOLEAN DEFAULT TRUE |
| `customer_orders` | Status CHECK, NUMERIC(25,2) total, created_at, nullable legacy user_id FK |
| `order_items` | Order/product FKs, positive quantity, price/subtotal snapshots; unique (order_id, product_id) |
| `stock_movements` | Signed delta, stock before/after, type, optional order/reason, timestamp; balance/type CHECKs |
| `order_idempotency` | Surrogate ID, user FK, client key, canonical payload, order FK, JSON response snapshot, timestamp |
| `order_status_history` | Order FK, nullable USER actor FK, actor_type USER/SYSTEM, previous/new status, changed_at, optional reason; transition/actor CHECKs and unique (order_id, new_status) |

Migration [V6](src/main/resources/db/migration/V6__users_order_ownership_and_scoped_idempotency.sql) adds users and ownership without changing old prices, statuses, stock, or journal entries. Existing orders retain `user_id = NULL` and are ADMIN-only; no owner or account is invented. New orders require an owner in the entity factory/service. The column remains nullable to preserve legacy data and allow legacy lifecycle updates; direct SQL is outside application authorization.

Old idempotency receipts are retained with NULL user_id and their exact payload/response text. They are archived outside authenticated users' replay scope. New calls use a partial unique index on `(user_id, idempotency_key)`; a separate partial unique index preserves legacy-key uniqueness. An old unscoped key does not recover an old order after this security upgrade. ADMIN can inspect that order by its ID. V1-V5 remain unchanged.

Migration [V7](src/main/resources/db/migration/V7__product_availability.sql) adds `products.active BOOLEAN NOT NULL DEFAULT TRUE`. Every existing product remains active and new products default to active in both Java and PostgreSQL. V1-V6 are unchanged. No stock, order, price snapshot, or inventory movement is rewritten.

Migration [V8](src/main/resources/db/migration/V8__manual_stock_adjustments.sql) extends only `ck_stock_movement_type` to accept MANUAL_ADJUSTMENT. V1-V7 and existing journal rows remain unchanged. The existing balance CHECK uses BIGINT arithmetic; nonnegative stock CHECKs, INTEGER storage bounds, foreign keys and history indexes remain in force. No new index is needed: adjustments use the existing product primary-key lock and product/time history index.

Migration [V9](src/main/resources/db/migration/V9__order_status_history.sql) adds status history without changing V1-V8 or backfilling old events. Order and actor foreign keys use RESTRICT. A CHECK accepts only null -> CREATED and the existing four lifecycle transitions; optional reason is nonblank and at most 500 characters. Unique (order_id, new_status) matches the existing acyclic lifecycle. The (order_id, id) index supports event pagination; an actor index supports foreign-key checks. The database validates individual rows, while the locked service enforces the actual transition sequence.

Migration [V10](src/main/resources/db/migration/V10__automatic_order_expiration.sql) preserves V1-V9 and existing events. Existing actors remain USER; a SYSTEM expiration event has no user FK and must describe CREATED -> CANCELLED with a reason. No system/admin account or old event is manufactured. A partial `(created_at, id) WHERE status='CREATED'` index supports the expiration cutoff and ordered scalar batches. [OrderExpirationIT](src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java) checks the actual candidate projection and a PostgreSQL EXPLAIN on 20,000 representative rows; the local plan is written to `target/order-expiration-explain.txt`. This is query-plan evidence, not a throughput benchmark.

Migration [V11](src/main/resources/db/migration/V11__index_manual_movement_reporting.sql) adds only a partial `stock_movements(created_at)` index for MANUAL_ADJUSTMENT/MANUAL_RESTOCK. V1-V10 and existing business data remain unchanged. This supports global manual-movement date ranges; the existing `(product_id, created_at, id)` index serves per-product history and cannot efficiently seek a global time range alone. The new index adds storage and maintenance for manual entries; order deduction/cancellation entries add no tuples to it. Query-plan evidence and deliberately omitted indexes are explained below.

User ownership, receipt-order and movement-reference foreign keys use RESTRICT. Order items use ON DELETE CASCADE for their parent order; there is no order-deletion API, and journal/receipt references protect recorded orders. A user_id index supports order FK checks; the scoped key index also covers receipt user FK lookups. Stock history uses `(product_id, created_at DESC, id DESC)`. The price/ID index supports selective price pages. No plain name index is claimed to accelerate `%keyword%`; pg_trgm is not installed. See [ProductSearchIT](src/test/java/com/example/ordermanagement/integration/ProductSearchIT.java) for generated SQL and measured query plans, not a throughput benchmark.

## API Endpoints

Base URL: `http://localhost:8080`. JSON bodies. Supply `Authorization: Bearer <access-token>` on protected endpoints.

| Method | Endpoint | Permission | Success |
| --- | --- | --- | --- |
| POST | `/api/auth/register` | Public; always creates CUSTOMER | 201 |
| POST | `/api/auth/login` | Public | 200, access token |
| GET | `/api/products` | Public | 200, page |
| GET | `/api/products/{id}` | Public | 200 |
| POST | `/api/products` | ADMIN | 201 + Location |
| PUT | `/api/products/{id}` | ADMIN; replace metadata only | 200 |
| DELETE | `/api/products/{id}` | ADMIN; no order/movement references | 204, empty body |
| POST | `/api/products/{id}/restock` | ADMIN | 200 |
| POST | `/api/products/{id}/adjust-stock` | ADMIN; signed nonzero delta, required reason | 200 |
| PATCH | `/api/products/{id}/availability` | ADMIN; set active, no stock change | 200 |
| GET | `/api/admin/products` | ADMIN; active/inactive catalog | 200, page |
| GET | `/api/products/{id}/stock-movements` | ADMIN | 200, page |
| POST | `/api/orders` | CUSTOMER or ADMIN; owner from principal | 201, or 200 replay |
| GET | `/api/orders` | CUSTOMER: own orders; ADMIN: all, including legacy | 200, summary page |
| GET | `/api/orders/{id}` | CUSTOMER owner or ADMIN | 200 |
| GET | `/api/orders/{id}/status-history` | CUSTOMER owner or ADMIN; legacy orders are ADMIN-only | 200, event page |
| POST | `/api/orders/{id}/confirm` | ADMIN; CREATED -> CONFIRMED | 200 |
| POST | `/api/orders/{id}/ship` | ADMIN; CONFIRMED -> SHIPPED | 200 |
| POST | `/api/orders/{id}/deliver` | ADMIN; SHIPPED -> DELIVERED | 200 |
| POST | `/api/orders/{id}/cancel` | ADMIN; CREATED -> CANCELLED | 200 |
| GET | `/api/admin/reports/sales/summary` | ADMIN; creation-cohort counts and delivered-order values | 200 |
| GET | `/api/admin/reports/sales/daily` | ADMIN; delivered-order values by UTC creation day | 200 |
| GET | `/api/admin/reports/sales/top-products` | ADMIN; quantity in delivered orders | 200 |
| GET | `/api/admin/reports/inventory/low-stock` | ADMIN; current stock at/below threshold | 200 |
| GET | `/api/admin/reports/inventory/adjustments` | ADMIN; manual movement totals in period | 200 |

Customer lookups use `findByIdAndUserId`; another customer's order and an absent order both return 404. ADMIN reads any order, including legacy unowned records. HTTP routes and service `@PreAuthorize` checks enforce roles. No client `role` or `userId` can override this: unknown JSON fields are rejected.

### Product metadata updates

POST `/api/products` keeps `ProductRequest` with required initial `stockQuantity`. PUT `/api/products/{id}` uses `UpdateProductRequest` with **only name, description and price**. Name and price are required; omitted/null description clears it. Metadata validation is unchanged: nonblank name <=120, optional description <=2000, price >=0.01 with at most 12 integer/2 fractional digits.

```http
PUT /api/products/1
Authorization: Bearer <ADMIN_ACCESS_TOKEN>
Content-Type: application/json

{"name":"Mechanical Keyboard","description":"Updated USB keyboard","price":64.90}
```

200 returns the complete `ProductResponse`, including the current `stockQuantity` and `active` flag. Both are preserved by PUT. This intentionally replaces the old contract: **remove stockQuantity from PUT bodies**. Sending it now returns **400**, even if equal to current stock, under the existing `fail-on-unknown-properties=true` rule. `active` is also rejected; use availability PATCH. Use restock for stock additions or adjust-stock for signed corrections. POST still requires stockQuantity and creates INITIAL_STOCK.

ProductService retains its write transaction, ADMIN method authorization, and product-row pessimistic lock. The entity constructor and `updateMetadata` share metadata validation; only the constructor sets initial stock. A metadata edit never writes a client stock value or creates an inventory movement. If an Order/restock changes inventory before a waiting PUT obtains the lock, PUT preserves that latest quantity. Orders that already exist retain their original unit-price/subtotal/total snapshots. Concurrent stale metadata edits still follow the existing last-writer behavior; this refactor does not add ETag/version preconditions. No schema migration or new framework is needed.

### Product availability

Public `GET /api/products` always filters `active=true` **before** pagination and count. Public `GET /api/products/{id}` returns 404 for inactive products, including when called by ADMIN. Adding `active=false` to a public URL cannot expose them. `ProductResponse` includes `active` in create/update/restock/adjustment/availability responses and both catalog views.

ADMIN uses `GET /api/admin/products?active=false` to find inactive products. `active=true` selects active products; omitted selects both. The same keyword/minPrice/maxPrice/inStock/page/size/sort rules apply as the public catalog. Both SecurityConfig and service method security require ADMIN. CUSTOMER receives 403, anonymous callers 401. ADMIN can use PUT, restock, adjustment, inventory history and availability endpoints with an inactive product ID; metadata updates/restock/adjustment do not automatically reactivate it.

```http
PATCH /api/products/1/availability
Authorization: Bearer <ADMIN_ACCESS_TOKEN>
Content-Type: application/json

{"active":false}
```

Illustrative 200 response:

```json
{"id":1,"name":"Mechanical Keyboard","description":"USB keyboard","price":59.90,"stockQuantity":20,"active":false}
```

Send `{"active":true}` to reactivate. `active` is required and non-null (400 otherwise); unknown JSON fields such as stockQuantity are rejected. A missing product returns 404. Repeating the same value returns 200 with the same state, without changing stock or adding a movement. Availability is separate from inventory; it does not introduce a new movement type. Creation and PUT DTOs cannot set active; use this PATCH.

Ordering and availability changes take the same `PESSIMISTIC_WRITE` product-row lock. OrderService checks active **after acquiring locks** and before mutating any stock: inactive returns 409 and the whole transaction, including any idempotency claim, rolls back. If deactivation commits first, a waiting create sees inactive and fails. If an order gets the lock first and commits, it remains valid; deactivation then stops subsequent purchases. If deactivation rolls back, the waiter can still buy. Multi-product lock ordering remains ascending ID.

Existing orders remain readable and keep their original financial snapshots. ADMIN can cancel an existing CREATED order and restore its stock even if a product is inactive; availability stays false. Inventory history remains available to ADMIN. DELETE still rejects order/movement references, including INITIAL_STOCK: deactivation is the way to stop selling without deleting history. A successful idempotent creation retry still replays its original order after deactivation; it is not a new purchase. Failed inactive purchases do not consume the key and may retry after reactivation.

No boolean-only index is added without query-plan evidence; existing product search indexes remain in use. Availability is a sale flag, not a timestamped audit log or a replacement for lifecycle/stock validation.

### Order listing, filtering, and pagination

`GET /api/orders` accepts optional `status`, `from`, `to`, `page`, and `size`. CUSTOMER scope always comes from the authenticated principal; ADMIN can list every owner and legacy orders with `user_id = NULL`. There is no client owner filter. Unrecognized query parameters (including `userId` and `sort`) are ignored and cannot change the server's scope or ordering.

| Parameter | Contract |
| --- | --- |
| status | Optional, case-sensitive enum: CREATED, CONFIRMED, SHIPPED, DELIVERED, CANCELLED |
| from / to | Optional inclusive createdAt bounds in ISO-8601 with `Z` or a numeric offset; encode `+` as `%2B` in a URL. Local dates/times without a timezone are rejected. `from` must not be after `to`. |
| page | Zero-based integer, default 0; nonnegative |
| size | Integer 1-100, default 20; `page * size` must not exceed 2147483647 |

Filters combine with AND **before** database pagination. Fixed sorting is `createdAt DESC, id DESC`; the ID breaks timestamp ties. Spring Data JPA Specification includes the ownership condition in both the result and count queries. The fluent DTO projection selects only `id`, `status`, `totalAmount`, `createdAt`; it does not load OrderItem or AppUser entities. This follows the [Spring Data DTO projection approach](https://docs.spring.io/spring-data/jpa/reference/3.5/repositories/projections.html). No schema change/migration is needed. The existing user_id index remains available for customer filtering; large result sets may still require database sorting, and no performance benchmark is claimed.

Success returns the existing `PageResponse` shape. `totalElements` counts only rows matching the caller's scope and filters. No matches or a page beyond the result set returns 200 with empty `content` and the correct totals. Invalid status/date/range/page/size/offset returns 400; no authentication returns 401. `GET /api/orders/{id}` still returns the unchanged detailed `OrderResponse` with items.

```http
GET /api/orders?status=CREATED&from=2026-11-01T00:00:00Z&to=2026-11-30T23:59:59Z&page=0&size=20
Authorization: Bearer <CUSTOMER_ACCESS_TOKEN>
```

Illustrative response for one matching order owned by the caller:

```json
{"content":[{"id":1,"status":"CREATED","totalAmount":119.80,"createdAt":"2026-11-21T06:01:00Z"}],"page":0,"size":20,"totalElements":1,"totalPages":1,"last":true}
```

### Order status history and optional transition reasons

`GET /api/orders/{id}/status-history?page=0&size=20` returns `PageResponse<OrderStatusHistoryResponse>`. CUSTOMER can read only its own order; another customer's order, a legacy unowned order or an absent order returns 404. ADMIN can read any order. Anonymous access returns 401. Ownership is resolved from the principal using the same repository predicate as order details; client userId cannot select an owner. Only this GET route is opened to CUSTOMER; lifecycle actions remain ADMIN-only.

Events are ordered by **id ASC**, the recording order for that order, independent of clock changes. `changedAt` is a UTC instant. Page defaults to 0, size to 20; size must be 1-100 and page*size must fit an int (400 otherwise). Empty history/out-of-range pages return 200 with correct totals. DTO conversion does not fetch order items or expose user email/password/hash.

Illustrative response after creation and confirmation:

```json
{"content":[{"id":1,"orderId":10,"previousStatus":null,"newStatus":"CREATED","changedAt":"2026-11-28T10:00:00Z","performedById":2,"reason":null,"actorType":"USER"},{"id":2,"orderId":10,"previousStatus":"CREATED","newStatus":"CONFIRMED","changedAt":"2026-11-28T10:01:00Z","performedById":1,"reason":"Payment verified","actorType":"USER"}],"page":0,"size":20,"totalElements":2,"totalPages":1,"last":true}
```

Creation records null -> CREATED with the order's creation timestamp and the creator as actor; its reason is null. Idempotent retries replay the existing receipt and add no event. The creation payload/canonical idempotency format and detailed OrderResponse remain unchanged.

All four existing ADMIN lifecycle endpoints accept an **optional** JSON body:

```http
POST /api/orders/10/confirm
Authorization: Bearer <ADMIN_ACCESS_TOKEN>
Content-Type: application/json

{"reason":"Payment verified"}
```

The same body contract applies to `/ship`, `/deliver` and `/cancel`; the endpoint determines the target status. Omit the body, send `{}`, or send `{"reason":null}` for no reason. A supplied reason is trimmed, must be nonblank and at most 500 characters; blank/overlong values and unknown fields such as performedById/status return 400. For these HTTP actions, the actor always comes from the authenticated principal. Existing bodyless requests keep working and lifecycle/stock rules are unchanged.

OrderService writes each event directly in the existing transaction, after the successful domain operation. Creation includes order/items, stock, stock movements, status history and any idempotency receipt. Cancellation includes state, restored stock, cancellation movements and status history. Confirm/ship/deliver include state and status history without further stock deductions. Failed/repeated transitions write no event; a history INSERT failure rolls back the order/stock, and a failed order/stock UPDATE rolls back any earlier history INSERT. Existing order-row locks serialize concurrent transitions; product locks remain ascending ID during inventory changes. The service overloads with/without reason both retain write transactions and ADMIN method authorization.

There are no POST/PUT/PATCH/DELETE history endpoints. The entity uses the same Hibernate @Immutable/updatable=false pattern as stock movements; this is application-level history protection, not a tamper-proof log against privileged SQL operators. V9 does not invent old actors/timestamps: pre-existing orders have empty or partial history, but future successful transitions are recorded, including ADMIN actions on legacy orders.

### Automatic expiration of unconfirmed orders

The existing business model deducts inventory when an order enters CREATED; that stock is held until fulfillment or cancellation. Automatic expiration therefore uses the existing **CREATED -> CANCELLED** transition and ORDER_CANCELLATION movements. No EXPIRED status or new HTTP mutation endpoint is introduced. Confirmed/shipped/delivered orders are never expired. Legacy unowned CREATED orders are eligible too; inactive products can still have held stock restored.

| Environment variable | Default | Accepted range / meaning |
| --- | --- | --- |
| `ORDER_EXPIRATION_ENABLED` | `true` | Enables/disables the scheduled task |
| `ORDER_EXPIRATION_TTL` | `30m` | 1 second to 365 days, measured from createdAt |
| `ORDER_EXPIRATION_BATCH_SIZE` | `100` | 1-500 scalar candidates per database query |
| `ORDER_EXPIRATION_POLL_INTERVAL` | `60s` | 1 second to 1 day, fixed delay after the previous sweep completes |
| `ORDER_EXPIRATION_INITIAL_DELAY` | `60s` | 0 to 1 day after application startup |

Set these in the ignored `.env` and load it using the existing local instructions, or use the optional API Compose profile; both read the same variables. Changes require an application restart. **Upgrade note:** old CREATED orders older than the configured TTL can be cancelled on the first sweep. Set `ORDER_EXPIRATION_ENABLED=false` before upgrading if existing unconfirmed orders need operator review. Changing TTL applies to existing orders; there is no per-order expiry snapshot.

[OrderExpirationScheduler](src/main/java/com/example/ordermanagement/order/OrderExpirationScheduler.java) delegates to a nontransactional sweep. The sweep captures one UTC Clock cutoff, selects only `(id, createdAt)` in oldest-first batches, and advances a `(createdAt, id)` keyset instead of using offsets over a shrinking result set. It continues past failed candidates, retries them on later sweeps, and never loads all orders/items into memory. Each sweep scans all currently eligible candidates in bounded pages; a large backlog or many lock timeouts can lengthen the interval between sweeps.

[OrderExpirationWorker](src/main/java/com/example/ordermanagement/order/OrderExpirationWorker.java) is a separate proxied bean with **REQUIRES_NEW**: each order commits or rolls back independently. It locks the order with PESSIMISTIC_WRITE and rechecks CREATED plus `createdAt <= cutoff` inside that transaction. [OrderCancellation](src/main/java/com/example/ordermanagement/order/OrderCancellation.java) shares the manual cancellation rules, locks products by ascending ID, validates overflow, restores stock and saves inventory movements. SYSTEM status history and all updates commit together. There is no fake admin identity or ambient SecurityContext requirement; HTTP role/ownership rules remain intact.

If confirmation locks first and commits, the expiration waiter sees CONFIRMED and skips. If expiration commits first, confirmation returns 409. Manual cancel and multiple schedulers serialize on the same lock: subsequent attempts see CANCELLED and do no work, so stock and history are not duplicated. Expiration is a **background policy, not a hard deadline at the confirm API**: after the TTL, confirmation can still win before a sweep locks the row. Application uptime, backlog, clock synchronization and database availability affect when cancellation happens.

A failed history/stock/status write rolls back that entire order transaction; the sweep logs the failure and continues. Lock timeout or stock-restoration overflow leaves the order CREATED for a later retry. Overflow still requires an operator to correct inventory; the task never drops stock or force-completes cancellation. A restart simply rescans PostgreSQL. Multiple instances can run the task safely via row locking, but there is no leader election, distributed lease, exhaustive deadlock proof or universal exactly-once guarantee.

Expiration does not delete or mutate an idempotency receipt. A retry of a previously successful POST still returns 200 with its original CREATED response; use GET to see the current CANCELLED state. A new intended purchase needs a new key.

For a short **local-only** demo, set TTL to `20s`, poll interval to `5s` and initial delay to `5s`, restart the API, then use requests 117-121 in [requests.http](requests.http). Create one order and leave it unconfirmed; after its deadline and a sweep, inspect CANCELLED, a SYSTEM event with `performedById: null`, and one stock restoration. Repeating the reads/retry does not restore inventory again. Restore the 30-minute default before the normal fulfillment demo. Automated business tests use a fixed Clock and SQL fixtures, never Thread.sleep to advance expiration time.

### ADMIN sales and inventory reporting

These endpoints require ADMIN in both the existing `/api/admin/**` HTTP rule and [AdminReportService](src/main/java/com/example/ordermanagement/report/AdminReportService.java) method security. Anonymous requests return 401; CUSTOMER returns 403. Reports are read-only and include all owners and legacy unowned orders. They do not change order lifecycle, stock, expiration or idempotency receipts.

**Meaning of sales:** only orders whose **current** status is DELIVERED contribute value or product quantity. CREATED, CONFIRMED, SHIPPED and CANCELLED still count in the summary but contribute no sales value. Manual and automatic cancellations are treated identically. Money uses original `customer_orders.total_amount` and `order_items.subtotal` snapshots with BigDecimal, never current catalog prices. No payment capture/refund data exists; these are **delivered-order values, not payment revenue**, profit or inventory valuation. The project still assumes one implicit currency.

**Dates:** sales are creation-cohort reports: `from`/`to` select **order createdAt**, not delivery/history/payment time. Daily grouping also uses UTC order creation date. For example, an order created on November 1 and delivered in December contributes to the November 1 cohort once DELIVERED. Past cohorts can change as fulfillment progresses; this is not an as-of historical status report. This choice includes pre-V9 delivered orders without inventing a missing delivery timestamp. The response explicitly returns `dateBasis: "ORDER_CREATED_AT"` and `timezone: "UTC"`.

`from` and `to` are optional ISO dates (`YYYY-MM-DD`), **both inclusive**, with years 0001-9999 and a maximum of 366 inclusive days. `to` defaults to today's UTC date; missing `from` defaults to 29 days before the resolved `to`. Reversed/oversized ranges, invalid dates and invalid result limits return 400. SQL compares `created_at >= startOfFromUtc AND created_at < startOfDayAfterToUtc`; fractional-second events on the final date are included without wrapping the indexed timestamp column in a WHERE function. Defaults use the shared Clock bean, independent of the JVM/session timezone.

| Report | Parameters beyond from/to | Result rules |
| --- | --- | --- |
| Sales summary | None | All five status keys; total/delivered counts, delivered sum and average. Average rounded half up to two decimals in SQL. Empty money/counts are zero. |
| Daily sales | `limit=31`, 1-366 | Nonempty creation days only, date ASC. Limit applies after grouping, so it truncates earliest output days rather than input orders. |
| Top products | `limit=10`, 1-100 | Delivered item quantity DESC, product ID ASC for ties; includes inactive products. Name/active are current metadata; value is item snapshot subtotal. |
| Low stock | `threshold=5` (nonnegative int), `active=true`, `limit=20` (1-100); **no date range** | Current stock <= threshold, including zero; stock ASC, ID ASC. active=false selects inactive only. Empty list is valid. |
| Adjustments | None | Movement createdAt range, explicitly `STOCK_MOVEMENT_CREATED_AT`; always two type rows, including zero rows when empty. |

Manual totals include **MANUAL_RESTOCK** and signed **MANUAL_ADJUSTMENT**, across active/inactive products: movement count, added/removed positive magnitudes and signed net quantity. INITIAL_STOCK, ORDER_DEDUCTION and ORDER_CANCELLATION are excluded. Quantities use long; SQL casts before negation to avoid int overflow. This is not a reconstruction of historical stock: older pre-journal changes were never backfilled, and current stock also reflects order movements.

[AdminReportRepository](src/main/java/com/example/ordermanagement/report/AdminReportRepository.java) executes one parameterized PostgreSQL SELECT per report using the existing Spring JDBC support. COUNT/FILTER, SUM, AVG/ROUND, GROUP BY and LIMIT run in the database; row mappers build scalar DTOs. Summary/daily query orders directly, avoiding order-total multiplication by item joins. Top products join items once and sum their quantities/subtotals. No entity graphs, lazy loading, per-product SELECTs or Java-side aggregation/pagination are used. Each SELECT has one PostgreSQL statement snapshot; separate HTTP report calls are not a shared cross-request snapshot.

The one-query count refers to report data access. Bearer authentication retains the existing fixed database user/role lookup before the service runs; it does not add one query per result row.

**Query plans and index tradeoffs:** [AdminReportingIT](src/test/java/com/example/ordermanagement/integration/AdminReportingIT.java) runs EXPLAIN ANALYZE/BUFFERS against the exact parameterized repository SQL, using 50,000 orders/items/movements and 10,004 products. It also measures the manual query without V11's index using transactional DROP INDEX followed by rollback, then with the restored index. Plans are saved locally in `target/admin-report-explain.txt`. The initial manual query scanned 50,000 movement rows to select 28 in a one-day period; the new partial time index targets that selective access pattern. Existing `customer_orders(created_at)` and `(order_id,product_id)` item indexes already support the tested sales ranges/joins, so no additional sales index is added. Low-stock uses a database scan/sort on this small catalog; a stock index would incur maintenance on every stock update from ordering, restock and adjustment. That write cost is intentionally avoided until a larger workload justifies it. These are fixture-specific plans, not production latency or throughput guarantees; LIMIT bounds output, not aggregate input work.

Examples below are **illustrative results from the integration fixture**, not seeded demo data. Actual values depend on your database. Use `Authorization: Bearer <ADMIN_ACCESS_TOKEN>` for each request; executable examples 122-131 are in [requests.http](requests.http).

```http
GET /api/admin/reports/sales/summary?from=2026-11-01&to=2026-11-02
```

```json
{"period":{"from":"2026-11-01","to":"2026-11-02","timezone":"UTC","dateBasis":"ORDER_CREATED_AT"},"totalOrders":7,"ordersByStatus":{"CREATED":1,"CONFIRMED":1,"SHIPPED":1,"DELIVERED":3,"CANCELLED":1},"deliveredOrders":3,"deliveredOrderValue":18.20,"averageDeliveredOrderValue":6.07}
```

```http
GET /api/admin/reports/sales/daily?from=2026-11-01&to=2026-11-02&limit=31
```

```json
{"period":{"from":"2026-11-01","to":"2026-11-02","timezone":"UTC","dateBasis":"ORDER_CREATED_AT"},"limit":31,"days":[{"date":"2026-11-01","deliveredOrders":2,"deliveredOrderValue":3.20},{"date":"2026-11-02","deliveredOrders":1,"deliveredOrderValue":15.00}]}
```

```http
GET /api/admin/reports/sales/top-products?from=2026-11-01&to=2026-11-02&limit=1
```

```json
{"period":{"from":"2026-11-01","to":"2026-11-02","timezone":"UTC","dateBasis":"ORDER_CREATED_AT"},"limit":1,"products":[{"productId":3,"name":"Inactive","active":false,"deliveredQuantity":3,"deliveredItemValue":15.00}]}
```

```http
GET /api/admin/reports/inventory/low-stock?threshold=5&active=true&limit=1
```

```json
{"threshold":5,"active":true,"limit":1,"products":[{"productId":2,"name":"Beta","stockQuantity":0,"active":true}]}
```

```http
GET /api/admin/reports/inventory/adjustments?from=2026-11-01&to=2026-11-02
```

```json
{"period":{"from":"2026-11-01","to":"2026-11-02","timezone":"UTC","dateBasis":"STOCK_MOVEMENT_CREATED_AT"},"movements":[{"type":"MANUAL_ADJUSTMENT","movementCount":2,"addedQuantity":5,"removedQuantity":3,"netQuantity":2},{"type":"MANUAL_RESTOCK","movementCount":2,"addedQuantity":14,"removedQuantity":0,"netQuantity":14}]}
```

### Validation, HTTP status, and errors

- Registration: normalized (trimmed/lowercased) email up to 254 characters; nonblank password 12-72 characters and at most 72 UTF-8 bytes. Passwords are never trimmed. Login validates email, nonblank password, and the same byte ceiling. Duplicate normalized emails return 409, including concurrent inserts.
- Product: nonblank name <=120, optional description <=2000, price >=0.01 with at most 12 integer/2 fractional digits. POST requires initial stock 0..2147483647; PUT accepts metadata only and any stockQuantity field returns 400.
- Order: 1-100 distinct non-null items, positive product IDs, integer quantity 1..1000000. Prices/totals are server-calculated. Missing products return 404; insufficient stock returns 409.
- Restock: quantity 1..2147483647, required trimmed reason <=500; resulting stock must fit INTEGER. Successful restock is not idempotent and adds stock again if repeated.
- Adjustment: required signed INTEGER `delta` !=0; required trimmed, nonblank `reason` <=500. Zero/missing/fractional/out-of-INTEGER input returns 400. A valid delta that would make stock negative or exceed 2147483647 returns 409 without changing stock/history.
- Search: optional `keyword` (trimmed, <=120, literal case-insensitive substring), inclusive nonnegative `minPrice`/`maxPrice` with min <= max, `inStock=true` (>0), false (=0), or omitted. All filters combine with AND.
- Pages: page >=0, size 1..100, page*size <=2147483647. Product defaults: page=0,size=20,sort=id,asc; sort fields id/name/price/stockQuantity, optional asc/desc. Non-ID sorts add ID ascending. History permits only createdAt,asc or createdAt,desc (default desc), with ID in the same direction for ties.

Errors use ApiError: `timestamp`, `status`, `error`, `message`, `path`, `fieldErrors`. 400 means invalid input; 401 means missing/invalid/expired bearer token or invalid credentials; 403 means authenticated but lacking role permission; 404 means absent/not-owned resource; 409 means business/idempotency/locking conflict; 500 hides internal details. Protected routes authenticate before validating business input. Authentication database/backend failures return generic 500 rather than misclassifying an outage as invalid credentials. Invalid login credentials have the same generic message whether the email exists or not. Registration intentionally reports duplicate emails with 409. Successful login is `Cache-Control: no-store`; no session cookie is issued.

### Idempotent order creation

Optional `Idempotency-Key`: 1-128 case-sensitive ASCII letters/digits or `.`, `_`, `:`, `-`, exactly one value without spaces. Scope is the authenticated user. Without it, each successful request creates a new order. New key: 201 + Location + `Idempotency-Replayed: false`. Same user/key/equivalent payload: 200 + Location + `Idempotency-Replayed: true`, returning the original creation snapshot without another stock/journal write. A different valid payload for that user/key returns 409. Different users may reuse the same key independently.

Payload identity is the sorted set of `(productId,quantity)` pairs; JSON whitespace, property ordering, and item ordering are insignificant. Duplicates still return 400. Replays keep original prices and CREATED status even after cancellation/fulfillment; GET returns current state. Keys are retained indefinitely; deletion/expiry is not implemented. Restock and stock adjustment do not support keys.

The coordinator claims `(user_id,key)` with `INSERT ... ON CONFLICT DO NOTHING` before product locks in READ COMMITTED. A competing insert waits for commit/rollback; a separate SELECT statement obtains the newly committed receipt. Rollback lets a waiting request claim and create. OrderService joins the coordinator's REQUIRED transaction; JDBC and Hibernate share it. A deferred database trigger rejects incomplete reservations at commit. Failures are not cached; a five-second lock timeout returns retryable 409 (Spring's PostgreSQL SQLSTATE translator handles 55P03). An indefinitely stalled live owner still needs database timeout/operator intervention; no lease takeover is implemented. These guarantees apply to retained receipts in this database, not exactly-once in all conditions. See [PostgreSQL unique checks](https://www.postgresql.org/docs/17/index-unique-checks.html) and [READ COMMITTED](https://www.postgresql.org/docs/17/transaction-iso.html).

### Stock adjustment and inventory history

INITIAL_STOCK records opening stock, including zero; ORDER_DEDUCTION is negative with an order reference; ORDER_CANCELLATION is positive with an order reference; MANUAL_RESTOCK is positive with a reason. MANUAL_ADJUSTMENT has a signed nonzero delta, a required reason, and no order reference. Every movement stores before/after snapshots and createdAt. No prior history is backfilled for legacy products. History is immutable through the API, not a tamper-proof audit system against database operators. Referenced products cannot be deleted, so new products with opening history return 409 on deletion; only unused legacy products can return 204.

ADMIN can correct damaged/miscounted inventory without changing metadata or availability:

```http
POST /api/products/1/adjust-stock
Authorization: Bearer <ADMIN_ACCESS_TOKEN>
Content-Type: application/json

{"delta":-3,"reason":"Damaged products"}
```

For a product named Keyboard priced 59.90 with stock 10, this returns 200:

```json
{"id":1,"name":"Keyboard","description":null,"price":59.90,"stockQuantity":7,"active":true}
```

The history endpoint then includes a MANUAL_ADJUSTMENT with `quantityDelta=-3`, `stockBefore=10`, `stockAfter=7`, `referenceOrderId=null`, the trimmed reason and a server timestamp. Use a positive delta, for example `{"delta":5,"reason":"Stock count correction"}`, to increase stock. Inactive products can also be adjusted; they stay inactive. Restock retains its existing positive-quantity contract and MANUAL_RESTOCK type.

[ProductService.adjustStock](src/main/java/com/example/ordermanagement/product/ProductService.java) starts a write transaction, acquires the same `PESSIMISTIC_WRITE` product-row lock used by ordering/restock/cancellation, reads stock before, and calls [Product.adjustStock](src/main/java/com/example/ordermanagement/product/Product.java). The domain method computes `(long) stockQuantity + delta`, checks both bounds, then changes state. The service saves the immutable movement in that same transaction. Any failed movement INSERT or stock UPDATE rolls back both. A waiting operation rechecks the committed stock after taking the lock. Adjustment locks only one product and never an order; multi-product orders still lock ascending product IDs, and cancellation locks the order first. No new lock-order cycle is introduced.

**Retry behavior:** adjustment is not idempotent. Repeating a successful POST applies the delta and adds a new movement again; an Idempotency-Key header does not deduplicate it. If a response is lost, inspect history/reconcile before retrying blindly. Only order creation currently implements persistent idempotency.

## How to Run

Requirements: JDK 21 for host execution; Docker Desktop in Linux-container mode with Compose v2/BuildKit; internet for first dependencies/images. No separate Maven installation is needed. Clone `https://github.com/22127433/order-management-api.git` and run commands from its root.

### Windows: initialize secrets and provision the first admin

```powershell
.\scripts\init-local.ps1
notepad .env
```

The initializer copies `.env.example` if necessary and generates a cryptographically random 32-byte Base64 JWT key only if missing/empty. It preserves an existing key and does not print it. In your ignored `.env`, set POSTGRES_PASSWORD. To provision an admin on first startup, set BOOTSTRAP_ADMIN_ENABLED=true and provide your own BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD (same validation as registration). There are no default credentials. Quote values containing `$` or `#` with single quotes. Never commit `.env`, JWTs, or actual credentials.

Bootstrap is disabled by default. When explicitly enabled, it creates ADMIN with BCrypt. It refuses to promote an existing CUSTOMER and never resets an existing admin password silently. After the first successful startup, set BOOTSTRAP_ADMIN_ENABLED=false and clear BOOTSTRAP_ADMIN_PASSWORD in `.env`; restart/recreate the API. Existing admin credentials keep working. No role-changing or password-reset endpoint is implemented.

### Windows: PostgreSQL in Docker, API on the host

```powershell
.\scripts\load-env.ps1
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run
```

Or use `.\scripts\run-local.ps1`. Spring Boot launched through Maven does not automatically load `.env`; the loader safely reads values as data into this process environment. Reload after editing it. Database-only `docker compose up -d` keeps working without JWT configuration. For an existing database, set DB_HOST/DB_PORT and use `run-local.ps1 -SkipDatabase`.

### Windows: both API and PostgreSQL in Docker

After configuring `.env`, no host JDK is required:

```powershell
docker compose --profile app up -d --build --wait
docker compose logs -f api
```

Default Compose without the app profile starts only PostgreSQL. The app profile waits for database health, then checks API `/actuator/health/readiness`. Dockerfile uses Maven 3.9.11/Java 21, a BuildKit Maven cache, unit/MVC tests during packaging, and a non-root Java 21 runtime. PostgreSQL integration tests run separately. Host ports bind to 127.0.0.1.

After changing bootstrap flags/password in `.env`, recreate the API with `docker compose --profile app up -d --wait api`. Stop containers while retaining data with `docker compose --profile app down`. The postgres_data volume persists data; changing POSTGRES_PASSWORD in `.env` does not change an initialized database's password. If ports are busy, adjust POSTGRES_PORT/SERVER_PORT before startup. Stop host Java with Ctrl+C.

### Swagger UI and health

- [Swagger UI](http://localhost:8080/swagger-ui/index.html): run register/login, then click **Authorize** and paste only the returned accessToken (Swagger adds Bearer). Use CUSTOMER or ADMIN credentials for the operation's permission.
- [OpenAPI JSON](http://localhost:8080/v3/api-docs), [YAML](http://localhost:8080/v3/api-docs.yaml): 25 documented business operations on 21 paths, with DTOs, errors, security requirements and correlation headers. Management endpoints are documented below rather than mixed into the business specification.
- [Health](http://localhost:8080/actuator/health): aggregate health, including database connectivity. Public GET/HEAD returns status and public probe-group names, 200 UP / 503 DOWN; no components or connection details, even for ADMIN. Individual probe responses contain only status.
- [Liveness](http://localhost:8080/actuator/health/liveness): application liveness state, deliberately independent of PostgreSQL. Restarting an application for a database outage can amplify an incident.
- [Readiness](http://localhost:8080/actuator/health/readiness): readiness state **and** database health. Returns 503 when refusing traffic or the database is unhealthy. Compose checks this URL. These probes are signals for the operator/platform; readiness does not itself block business routes or configure an external load balancer. See [Spring Boot 3.5 probe guidance](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html#actuator.endpoints.kubernetes-probes).
- `/actuator/metrics` and `/actuator/metrics/{name}`: GET requires an ADMIN bearer JWT (401 anonymous, 403 CUSTOMER). JVM memory, process uptime/CPU, HTTP request counts/timings and Hikari pool metrics are available through Boot/Micrometer. Other management routes, including `env`, `configprops`, `heapdump`, `loggers` and component-specific `health/db`, remain denied; JMX endpoints are disabled. No Prometheus registry/server is installed.

### Logs and basic monitoring

The existing Boot SLF4J/Logback stack writes to stdout. `INFO` records committed order creation, lifecycle/cancellation (USER or SYSTEM), initial stock, manual restock and signed adjustment. Scalar order/product IDs, enum values and stock counts are sufficient to cross-reference database journals; logs omit actors' IDs/emails, reasons, monetary totals, idempotency keys, bodies, passwords and bearer tokens. Order creation/cancellation represent their associated inventory changes without emitting a second per-item success log. Idempotent replay produces no new creation event.

Business success events register a transaction synchronization and run **after the outer transaction commits**, including keyed order creation. Rollbacks produce no success event. Diagnostic logs are not a durable audit outbox: a process crash or log sink failure after commit can lose an event. PostgreSQL stock movements/status history remain the source of audit data.

Each request receives an `X-Correlation-ID` response header before authentication. One supplied canonical UUID is reused; absent, malformed or multiple values receive a new UUID. This diagnostic ID is independent of JWT identity and `Idempotency-Key`. It appears as `correlationId=...` throughout synchronous service/error logs via MDC and is removed in `finally`, including 401/403 and exceptions. It is not automatically propagated to new executor threads or background scheduling; scheduled events normally show `correlationId=none`.

`DEBUG` adds a single request-completion line with the server route **template**, status and duration, never a raw URL/query/body/header. Expected business/locking/data conflicts produce one `WARN` category in the exception advice. Unexpected request/authentication backend failures produce `ERROR` with exception type and, for MVC failures, an application source location. Exception messages, cause messages and throwable dumps are intentionally omitted because they can contain SQL/user values. SQL/bind and Hibernate SQL-error message logging are disabled; enable detailed diagnostics only against sanitized test data. Do not turn on root/Security/SQL TRACE in a real-data environment. Validation errors and authentication denials do not produce a second error-level log.

On Windows, after the environment/database setup above:

```powershell
# Optional: enable only this application's safe DEBUG messages for the current process.
$env:APP_LOG_LEVEL = 'DEBUG'
New-Item -ItemType Directory -Force .cache | Out-Null
.\mvnw.cmd spring-boot:run 2>&1 | Tee-Object -FilePath .cache/local-api.log
```

In another terminal:

```powershell
$correlation = [guid]::NewGuid().ToString()
$response = Invoke-WebRequest 'http://localhost:8080/api/products?page=0&size=5' -Headers @{'X-Correlation-ID'=$correlation}
$response.Headers['X-Correlation-ID']
Select-String -Path .cache/local-api.log -SimpleMatch $correlation
Invoke-RestMethod 'http://localhost:8080/actuator/health/liveness'
Invoke-RestMethod 'http://localhost:8080/actuator/health/readiness'
# Use an ADMIN access token obtained by login in this terminal; never commit it.
Invoke-RestMethod 'http://localhost:8080/actuator/metrics/http.server.requests' -Headers @{Authorization="Bearer $adminToken"}
```

For container stdout, use `docker compose --profile app logs -f api`. Set `APP_LOG_LEVEL=DEBUG` in your ignored `.env` and recreate the app container if needed; default is INFO. `/actuator/metrics/jvm.memory.used`, `/actuator/metrics/process.uptime` and `/actuator/metrics/hikaricp.connections.active` help distinguish memory, request and database-pool issues. HTTP metric URI tags are framework route templates; no custom tags contain order/product/user IDs, correlation IDs or client text. Metrics are in-process and reset on restart, with no persistent dashboard, alerting, distributed tracing, percentiles/SLA or direct lock-wait instrumentation configured. ADMIN metrics authentication rechecks the user in PostgreSQL, so those endpoints can become unavailable during a database outage. Probe checks should omit Authorization; invalid bearer tokens are rejected even on public routes. Restrict network access and retain logs under an operator policy; stdout collection/rotation is deployment responsibility.

Set API_DOCS_ENABLED=false to disable both Swagger and the spec. Authorization is not persisted by Swagger across reloads. Public endpoints can still return 401 if an invalid bearer token is explicitly supplied. The root `/` is not an API endpoint.

### Windows: guided local demo

With the API running, open another PowerShell terminal:

```powershell
.\scripts\demo.ps1
```

It prompts for the local ADMIN credential, logs in, registers a fresh CUSTOMER, and uses that customer for ordering/retries. ADMIN performs catalog, inventory, and lifecycle actions. It accepts loopback HTTP(S) URLs only; use `-BaseUrl http://localhost:8081` for a different port. It does not print passwords or JWTs. Each run intentionally adds one CUSTOMER, two uniquely named products, and two orders. IDs and the non-secret idempotency key are printed for inspection as ADMIN in Swagger. These records remain; no startup product/order seed or automatic history deletion occurs.

The script checks this sequence using actual returned IDs and HTTP statuses:

1. Register/login -> create keyboard (20 units) and mouse (10) -> case-insensitive search with price/stock filters and pagination -> metadata-only PUT.
2. Create a two-product order (139.79), retry the same key (200, same order), reject a different payload (409), and verify keyboard stock 18. CUSTOMER sees only its order summary; anonymous listing returns 401.
3. ADMIN confirms, ships and delivers **that same keyed order**, checking stock stays 18 at each step. CUSTOMER cannot confirm; cancellation/repeated delivery of the delivered order return 409.
4. Deactivate twice; public detail returns 404 and search hides it. ADMIN still lists it. New purchases return 409; the existing order remains readable and the committed key still replays its original CREATED snapshot.
5. While inactive, adjust -3 (damaged), restock +5, adjust +2 (count correction): stock becomes 22 without reactivating. Reactivate; retry the earlier rejected key successfully, then cancel that second order once. CUSTOMER order pagination returns two summaries.
6. Read stock history, validate the full before/delta/after chain and rejection cases. Final keyboard stock is **22**, active=true, with **7 movements**: `+20, -2, -3, +5, +2, -1, +1`.

For manual requests, use the presentation route at the top of [requests.http](requests.http). Its numbered examples are an extended regression collection with their own stock assumptions; they are not the same sequence as the automated demo. The fulfillment request includes a key and an adjacent named retry before confirm/ship/deliver.

### Configuration

| Variable | Default | Purpose |
| --- | --- | --- |
| POSTGRES_PASSWORD | Required | Database password |
| POSTGRES_DB / POSTGRES_USER | order_management / order_app | Database name/user |
| POSTGRES_PORT / SERVER_PORT | 5432 / 8080 | Published host ports |
| DB_HOST / DB_PORT | localhost / POSTGRES_PORT | Host Java database overrides |
| JWT_SECRET_BASE64 | Required for API; no fallback | At least 32 random bytes, Base64-encoded |
| BOOTSTRAP_ADMIN_ENABLED | false | Explicit one-time operator action |
| BOOTSTRAP_ADMIN_EMAIL / BOOTSTRAP_ADMIN_PASSWORD | Empty | Operator-supplied bootstrap credentials |
| API_DOCS_ENABLED | true | Swagger/spec toggle |
| APP_LOG_LEVEL | INFO | Application package logging; DEBUG adds safe request summaries |
| API_IMAGE | Empty; required for production Compose | Tested API image tag or digest |
| POSTGRES_IMAGE | postgres:17-alpine | Production database image; stay on major 17 and record tested digests |
| POSTGRES_ADMIN_USER / POSTGRES_ADMIN_PASSWORD | postgres / empty | Separate production database administrator; password required |
| DB_POOL_MAX_SIZE | 10 | Production Hikari pool maximum |

Compose sets internal database host=postgres, port=5432, and API port=8080. JWT issuer/audience are order-management-api; TTL is 15m in application.yml. Configuration validates TTL from 1 minute to 1 hour. Invalid/missing signing keys fail startup. .gitignore and .dockerignore exclude real env files, credentials, private keys, caches, and build output.

## Production Deployment: Linux and Docker Compose

This is a **single-server deployment baseline**, not a claim of high availability or security certification. No cloud account, paid resource, registry publication or public deployment is created by this repository. Use a Linux server you control, with Docker Engine + Compose v2, Git, curl, OpenSSL, Python 3 (secret initialization below) and a maintained Nginx installation. Allow capacity for the API's 1 GiB limit, PostgreSQL's 512 MiB limit, OS/proxy and image builds; measure actual workload before sizing. [Docker's Ubuntu installation guide](https://docs.docker.com/engine/install/ubuntu/) includes supported installation/firewall guidance. Only SSH and HTTPS/HTTP should be reachable from outside; database port 5432 and backend port 8080 are not public services.

```mermaid
flowchart LR
    Client -->|HTTPS :443| Nginx[Host Nginx]
    Nginx -->|127.0.0.1:8080| API[Spring Boot prod]
    API -->|Private Compose network| PostgreSQL[(PostgreSQL 17 + named volume)]
```

### Profiles, image and database safety

| Configuration | Behavior |
| --- | --- |
| Common `application.yml` | JPA validate, Flyway enabled/checksums validated, clean/baseline/out-of-order disabled, safe Actuator, graceful shutdown |
| `dev` (default) | Existing local/Windows flow and optional Swagger; environment-provided secrets |
| `test` | Shared Spring integration fixtures activate this profile, supply ephemeral PostgreSQL/JWT credentials, disable bootstrap/scheduled expiration; MVC slices load only web beans |
| `prod` | Explicit DB coordinates/user/password, bounded Hikari pool, Swagger disabled regardless of development `API_DOCS_ENABLED`, INFO logging, forwarded headers ignored |

`compose.production.yaml` is **standalone**: do not merge it with `compose.yaml`, which publishes the development database port. Production uses a distinct stable project name (`order-management-prod`) and its own `order-management-prod_postgres_data` named volume. The database has no published port. The API binds only `127.0.0.1:${SERVER_PORT}:8080`; container port stays 8080. Its root filesystem is read-only, `/tmp` is a bounded tmpfs, Linux capabilities are dropped and privilege escalation is disabled. Dockerfile keeps the existing multi-stage Maven/Java 21 build and unit/MVC checks, runs the JVM as UID/GID 10001, handles SIGTERM directly, includes readiness health checking and a source revision label. The JVM uses a bounded fraction of container memory and exits on OOM; this is not a measured capacity guarantee.

On a **new empty production volume**, [init-app-user.sh](deploy/postgres/init-app-user.sh) creates the application DB role without superuser/role/database-creation/replication privileges. The separate PostgreSQL administrator initializes the cluster; the API only receives the application password. The app owns this database/schema so Flyway can apply DDL. Separating a migration-only owner from a narrower runtime role is a future hardening step. Initialization does not run again on an existing volume: changing `.env` does not rotate an existing DB password or recreate roles/data. Do not point this stack at a populated development volume and expect initialization to retrofit it.

### Build and first startup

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

### HTTPS through the host reverse proxy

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

### Secrets and operational configuration

`.env.example` contains empty secret placeholders only. Protect the real `.env` with mode 0600 and a non-world-writable parent directory; `.env*`, credential/key files and backup archives are excluded from Git/build context. Do not run `docker compose config` without `--quiet` or publish full `docker inspect`/environment output: container environment values are readable by host root/Docker administrators. Environment variables are the baseline here, not a secret vault. Use a protected operator secret store and limit Docker-group access; a future file-based/managed secret integration must be configured and tested explicitly.

Rotate the app DB password in PostgreSQL and the protected environment together during a maintenance window; changing the initialization variables alone has no effect on an existing cluster. Rotate the DB administrator separately. Rotating `JWT_SECRET_BASE64` invalidates all existing HS256 tokens because only one signing key is supported. Disable and clear one-time bootstrap credentials after use. Never expose DB credentials to Nginx or the internet. Recreate API containers to apply changed configuration.

### Backup, upgrades and rollback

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

Flyway applies the next versioned migrations before JPA validation/application readiness. V1–V11 are preserved; checksum mismatches fail startup. There is no automatic clean, `ddl-auto=create/update/create-drop`, automatic baseline or automatic repair. Fix the release/migration deliberately; never edit applied migration files to make deployment pass. Tests cover clean installs and each V1–V10 baseline upgraded to V11. A migration failure is not a reason to delete the database.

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

### Post-deployment smoke checklist

- [ ] Both services healthy; API runs as UID 10001 with read-only root, DB has no host port and API binds loopback only.
- [ ] Readiness and liveness return 200 internally; root/probes reveal no database/component details. An unhealthy DB causes readiness to fail without making liveness depend on DB.
- [ ] Flyway is at the expected version (currently V11), validates checksums and preserves pre-release rows; no test accounts/demo products were seeded.
- [ ] HTTPS has a trusted, correctly named, renewable certificate; HTTP redirects, backend ports are inaccessible externally and Swagger/Actuator are blocked by Nginx.
- [ ] Anonymous protected requests return 401; CUSTOMER cannot manage inventory/read another owner's order; ADMIN login works and bootstrap is now disabled/cleared.
- [ ] With operator-approved disposable data, create an order, retry its idempotency key and verify one order/deduction; confirm/ship/deliver and inspect histories. Do not blindly retry uncertain restock/adjustment calls.
- [ ] Response correlation ID can be found in application logs; logs contain no passwords/JWT/body. Inspect JVM/HTTP/pool metrics internally as ADMIN.
- [ ] Replacing containers preserves DB data; a recent encrypted off-host backup exists and an isolated restore has been tested; previous image and recovery instructions are available.
- [ ] Graceful stop completes within the configured window, and restart alerts/renewal/backup schedules have an assigned operator.

[smoke-production.sh](scripts/smoke-production.sh) covers the container/configuration subset using generated secrets and a disposable `oma-smoke-*` project: fresh/repeated Flyway, role privileges, endpoint exposure, graceful stop, persistence and dump/restore. It never accepts a production project/env file and removes only its own test volume. It does not contact a real domain, verify real certificate renewal/firewalls, simulate production load or execute the authenticated business demo.

## Example Requests & Responses

[requests.http](requests.http) uses VS Code REST Client prompts for credentials so secrets need not be written into the tracked file. Register a CUSTOMER and run CUSTOMER/ADMIN login requests first, then numbered examples. Named responses supply actual IDs and tokens. Login again after access-token expiry. Swagger example IDs are illustrative, not existing records. The placeholders below must be replaced locally; do not commit real tokens/passwords.

Register and log in:

```http
POST /api/auth/register
Content-Type: application/json

{"email":"customer@example.com","password":"<YOUR_LOCAL_CUSTOMER_PASSWORD>"}
```

201 returns only id, email, role=CUSTOMER, createdAt. POST `/api/auth/login` with the same fields returns 200:

```json
{"accessToken":"<ACCESS_TOKEN>","tokenType":"Bearer","expiresIn":900,"user":{"id":2,"email":"customer@example.com","role":"CUSTOMER","createdAt":"2026-11-18T06:00:00Z"}}
```

Create Product (ADMIN):

```http
POST /api/products
Authorization: Bearer <ADMIN_ACCESS_TOKEN>
Content-Type: application/json

{"name":"Keyboard","description":"USB","price":59.90,"stockQuantity":20}
```

201 + Location returns `{ "id":1,"name":"Keyboard","description":"USB","price":59.90,"stockQuantity":20,"active":true }`.

List Products (public):

```http
GET /api/products?keyword=KEYboard&minPrice=10&maxPrice=100&inStock=true&page=0&size=10&sort=price,asc
```

200 returns `content`, zero-based `page`, `size`, filtered `totalElements`, `totalPages`, `last`.

Create Order (CUSTOMER or ADMIN):

```http
POST /api/orders
Authorization: Bearer <CUSTOMER_ACCESS_TOKEN>
Idempotency-Key: checkout-example-1
Content-Type: application/json

{"items":[{"productId":1,"quantity":2}]}
```

Illustrative 201 response (assuming authenticated user ID 2):

```json
{"id":1,"status":"CREATED","totalAmount":119.80,"createdAt":"2026-11-18T06:01:00Z","items":[{"id":1,"productId":1,"quantity":2,"unitPrice":59.90,"subtotal":119.80}],"userId":2}
```

Get Order: `GET /api/orders/1` with its owner's token or an ADMIN token -> 200. A different CUSTOMER token -> 404. Cancel Order: `POST /api/orders/1/cancel` with ADMIN -> 200 CANCELLED, stock restored once; repeat -> 409. CUSTOMER cancellation -> 403. For a separate order, ADMIN calls confirm -> ship -> deliver; stock is unchanged by these actions.

Validation Error: creating an order with quantity=0 returns 400 after authentication:

```json
{"timestamp":"2026-11-18T06:02:00Z","status":400,"error":"Bad Request","message":"Request validation failed","path":"/api/orders","fieldErrors":[{"field":"items[0].quantity","message":"must be greater than 0"}]}
```

Insufficient Stock Error: with 18 keyboards remaining, quantity=21 returns 409 with message `Insufficient stock for product 1: requested 21, available 18`; stock/order/receipt/journal changes roll back. Invalid token returns 401 with WWW-Authenticate: Bearer; valid CUSTOMER attempting restock returns 403. Every error retains the shared ApiError shape.

## Testing

Run from the repository root on Windows:

```powershell
.\mvnw.cmd test
.\mvnw.cmd verify -Pintegration
```

Linux/macOS:

```sh
./mvnw test
./mvnw verify -Pintegration
```

The first command runs unit/MVC tests without Docker, a database, .env or production secrets. The integration profile also runs real PostgreSQL Testcontainers; Docker must be available. Test credentials/signing keys are generated at runtime. Surefire discovers *Test, Failsafe discovers *IT. `verify` includes the unit/MVC suite again; those repeated executions are not added twice to the totals below.

Local production-profile and final-review verification on **29 November 2026**, Windows / Java 21 / Maven Wrapper 3.9.11: `clean verify -Pintegration` completed with **BUILD SUCCESS**. Full verification passed **814** cases across **40** classes, with **zero failures, errors or skipped tests**:

| Group | Passed | Evidence |
| --- | ---: | --- |
| Unit | 281 | Domain/Mockito service tests and real Nimbus JWT validator tests; no database |
| MVC slice | 249 | HTTP binding, validation, error shape and security filters; business services/repositories mocked |
| PostgreSQL integration | 284 | Real JPA/JDBC transactions, SQL constraints, ownership, HTTP authentication, migrations and controlled lock races |

XML reports are generated in `target/surefire-reports` and `target/failsafe-reports`, excluded from Git. Current full-run evidence is `.cache/portfolio-final-verify.log` and `.cache/portfolio-final-evidence.json`. The 804-case observability result and earlier 766/706/668/593-case results are historical; the standalone `test` on 28 November passed 530 cases. Counts include parameterized cases and count each case once; they are not coverage percentages or performance results.

| Verification area | Main integration evidence |
| --- | --- |
| JWT, BCrypt, permissions, ownership, scoped keys | [AuthenticationAuthorizationIT](src/test/java/com/example/ordermanagement/integration/AuthenticationAuthorizationIT.java) |
| Order lifecycle, stock restoration, price snapshots, metadata/order locking | [OrderManagementIT](src/test/java/com/example/ordermanagement/integration/OrderManagementIT.java) |
| Durable replay, payload mismatch, competing claims, rollback/retry | [OrderIdempotencyIT](src/test/java/com/example/ordermanagement/integration/OrderIdempotencyIT.java) |
| Search SQL/price index, database pagination and literal keyword handling | [ProductSearchIT](src/test/java/com/example/ordermanagement/integration/ProductSearchIT.java) |
| Inactive public visibility, ADMIN catalog, deactivation/order races | [ProductAvailabilityIT](src/test/java/com/example/ordermanagement/integration/ProductAvailabilityIT.java) |
| CUSTOMER scope, ADMIN legacy orders, summary projection without item queries | [OrderListingIT](src/test/java/com/example/ordermanagement/integration/OrderListingIT.java) |
| Restock/adjustment, history, overflow, SQL failure rollback, inventory races | [InventoryManagementIT](src/test/java/com/example/ordermanagement/integration/InventoryManagementIT.java) |
| Status creation/transitions, actor/reason, ownership, SQL rollback in both directions, idempotent replay and controlled transition races | [OrderStatusHistoryIT](src/test/java/com/example/ordermanagement/integration/OrderStatusHistoryIT.java) |
| Empty database and each V1-V10 baseline upgraded to V11; preserved data and USER attribution, no invented history/accounts | [MigrationCompatibilityIT](src/test/java/com/example/ordermanagement/integration/MigrationCompatibilityIT.java) |
| Fixed-clock deadlines, repeated execution, multi-batch failures/retry, SQL rollback, confirmation/cancel/scheduler races and expiration index plan | [OrderExpirationIT](src/test/java/com/example/ordermanagement/integration/OrderExpirationIT.java) |
| ADMIN scalar aggregates, empty data, snapshots, UTC/calendar boundaries, role authorization and exact-SQL EXPLAIN plans | [AdminReportingIT](src/test/java/com/example/ordermanagement/integration/AdminReportingIT.java) |
| Commit/rollback-safe business logs, replay/cancellation, real bearer metrics permissions, sanitized health/probes and readiness state | [ObservabilityIT](src/test/java/com/example/ordermanagement/integration/ObservabilityIT.java) |
| All 25 operations: DTOs, permissions in documentation, success/error statuses, Swagger HTTP assets | [ApiDocumentationIT](src/test/java/com/example/ordermanagement/integration/ApiDocumentationIT.java) |

Rollback tests deliberately fail SQL writes and inspect persisted state after the transaction ends. Controlled concurrency tests observe PostgreSQL `pg_stat_activity.wait_event_type = 'Lock'` before releasing the first transaction. Mockito tests do not prove either behavior; these races do not exhaust all possible schedules.

The [GitHub Actions workflow](.github/workflows/ci.yml) checks Docker, then runs `./mvnw -B -ntp verify -Pintegration` on push/PR with Java 21. It subsequently builds/loads the multi-stage Docker image with Buildx/GitHub cache and runs the isolated production Compose smoke script. The job timeout is 30 minutes; image publication and deployment are disabled. Tests include fresh migration, V1-V10 upgrades to V11 and the production non-superuser/profile checks. The Unix wrapper/shell scripts use LF endings. Local results do not establish that a GitHub Actions run passed.

Docker Compose smoke verification on **21 November 2026** also built the API with the then-current Dockerfile and ran `scripts/demo.ps1` twice: first on a fresh database, then on the populated database. Both runs completed with stock 22 and seven movements per new keyboard. Headless Chrome rendered the then-current 19 Swagger operations with Authorize. PostgreSQL-only Compose worked without JWT configuration; login and an existing token still worked after recreating the API with bootstrap disabled and its password removed. The isolated verification stack/volume and temporary credentials were cleaned up. These smoke checks are additional to the JUnit count.

Current production tooling verification on **29 November 2026** built `order-management-api:production-verification` (including 530 passing unit/MVC cases inside the builder), then passed `scripts/smoke-production.sh` on Docker Desktop Linux containers / Engine 27.3.1 / Compose 2.30.3. The isolated stack verified UID 10001, read-only API root, loopback API/private DB, disabled production Swagger, protected management routes, V11 migrations, idle graceful stop, persistence across container recreation and a custom-format dump/restore into an isolated database. The smoke script normalizes Windows CLI line endings, inspects actual DB port bindings and accepts SIGTERM exit 143 only alongside a graceful-completion log. `nginx -t` also passed using a temporary self-signed certificate with no network or published port. Evidence: `.cache/portfolio-docker-build.log`, `.cache/portfolio-production-smoke-final.log`, `.cache/production-nginx-check.log`. These checks do not verify a real Linux server, active-request draining under load, public TLS renewal, DNS/firewalls, GitHub Actions execution or production traffic.

## Design Decisions

- **Password storage:** BCrypt cost 12 with a fresh salt; no reversible password encryption. Validate 72 UTF-8 bytes before hashing so long Unicode passwords cannot be silently truncated. Normalize emails, never passwords. Hashing/verification uses Spring's PasswordEncoder and DaoAuthenticationProvider. See [Spring password storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html).
- **JWT:** HS256 is sufficient for one issuing/verifying monolith. A random environment-provided key is mandatory. Spring/Nimbus verifies signatures with the pinned algorithm, issuer/audience, required numeric subject/role/iat/exp, timestamps, and 30-second clock leeway. JWTs are signed, not encrypted; they contain no password/hash/email. Replacing the secret invalidates existing tokens. See [Spring Resource Server JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).
- **Identity freshness:** Each JWT request rechecks the database account and role. Deleted accounts or changed roles invalidate old tokens. No HTTP session, refresh token, logout endpoint, individual token denylist, password reset, or role-change API is implemented. Access tokens otherwise remain usable until expiry; production deployment would need HTTPS and an appropriate abuse/rate-limit policy.
- **Authorization:** Request matchers and method security check roles; repository ownership predicates protect Order reads. A role alone is not ownership. HTTP cancellation remains ADMIN-only; the internal expiration worker is a separate SYSTEM operation with no new API or user impersonation. User IDs/roles cannot be assigned through registration/order request DTOs.
- **CSRF/CORS:** CSRF is disabled because authentication uses explicit bearer headers with no cookie/basic/form session. This choice must be revisited if cookie authentication is introduced. No permissive cross-origin policy is added.
- **Transactions/locking:** Order creation, cancellation, restock, signed adjustment and movements retain their write transactions and pessimistic product locks. Products are locked in ascending ID order; lifecycle/cancel lock the order first. Adjustment locks one product, checks bounds using long arithmetic, and writes its movement in the same transaction. Idempotency claims precede product locks. Authorization does not replace database concurrency controls.
- **Migration compatibility:** Keep legacy owners/receipts NULL and ADMIN-only/archived rather than guessing user ownership. New application-created orders always have an owner. Schema nullability is an explicit compatibility limitation, not a claim that raw SQL obeys authorization. Core order URLs/payloads remain; protected endpoints require authentication, and metadata PUT intentionally excludes the former stockQuantity field.
- **Scope:** One application/database, constructor injection, DTO boundaries, explicit Flyway migrations, and targeted indexes. No extra infrastructure is needed for these portfolio features.

## Current Limitations and Technical Risks

- **Authentication operations:** No refresh tokens, individual token revocation/logout, password reset, rate limiting, or user/role administration. HS256 uses one environment-provided key; replacing it invalidates all tokens. Production hosting would need HTTPS and secret lifecycle management. Duplicate-email registration intentionally returns 409.
- **Retry retention:** Order receipts have no expiry/cleanup. Restock and adjustment are not idempotent; an uncertain successful response must be reconciled before retry. A live stalled transaction has no application lease takeover; the five-second lock timeout limits waiters, not total transaction duration.
- **Stock reservations:** CREATED orders hold deducted stock until fulfillment or manual/automatic cancellation. Expiration is a scheduled soft deadline, not a payment timeout/SLA. If inventory has since been increased to capacity, cancellation fails for overflow and leaves order/stock/history unchanged; the scheduler retries and logs the failure, but operator intervention is needed to free capacity. Multiple instances can repeat scans; there is no task leadership or operational alerting system.
- **Audit scope:** No backfill for legacy stock or pre-V9 order status events; stock movements have no actor-user field, and availability changes have no audit history. Order status events record their authenticated USER actor or SYSTEM expiration attribution and optional reason. Immutability is enforced through application mapping/API, not against direct database administrators. Legacy orders/receipts retain nullable ownership as documented.
- **Concurrency and scale:** Metadata edits use the product lock but have no @Version/ETag to detect stale edit intent. Page size/offset bounds do not make large offsets cheap. Name substring search has no trigram index; order filters may need composite indexes after representative EXPLAIN measurements. Controlled lock-race tests are not exhaustive stress tests or throughput benchmarks.
- **Business scope:** No payment, currency conversion, tax/discount calculation, carrier integration, frontend, or distributed transaction. Monetary values use a single implicit currency; production currency rules are not modeled.
- **Reporting scope:** Sales use UTC creation-date cohorts and current DELIVERED status, not payment or delivery dates and not historical as-of statuses. Past cohorts can change with fulfillment. Manual summaries cannot reconstruct pre-journal stock. Date/result bounds do not guarantee query latency for arbitrarily large datasets; reports execute on the primary PostgreSQL database with no warehouse or cache.
- **Observability scope:** Logs are best-effort diagnostics after commit; database journals provide durable history. MDC covers the synchronous servlet request, with no automatic cross-thread propagation. Metrics reset on restart; no external log storage, retention, alerting or distributed traces are provided. Safe failure logs intentionally exclude exception messages/causes and may require sanitized reproduction for deeper diagnostics.
