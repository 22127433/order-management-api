# TechNest — Order Management & Storefront

**Personal project · Java 21, Spring Boot, PostgreSQL** · [GitHub](https://github.com/22127433/order-management-api)

- Built a bilingual React storefront and Spring Boot monolith with SKU-based inventory, owned customer orders, COD checkout and admin fulfillment.
- Kept checkout, stock movements, cart clearing and order histories atomic with PostgreSQL transactions, pessimistic row locks and consistent lock ordering.
- Handled checkout and inventory retries using durable, user-scoped PostgreSQL idempotency receipts, including concurrent requests and rollback/retry scenarios.
- Secured browser sessions with JWT authorization, rotating refresh tokens and CSRF protection; verified business flows with PostgreSQL integration and browser tests.

Use these four bullets for a one-page CV. They describe implementation and verification work without claiming production traffic, measured performance gains or online payment processing. Current evidence and limits are in [WEBSITE_IMPLEMENTATION.md](WEBSITE_IMPLEMENTATION.md); the older [PORTFOLIO_REVIEW.md](PORTFOLIO_REVIEW.md) describes its dated API-only snapshot.
