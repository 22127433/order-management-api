# Order Management API

**Personal project · Java 21, Spring Boot, PostgreSQL** · [GitHub](https://github.com/22127433/order-management-api)

- Built an order API with JWT role-based authorization and ownership-scoped queries to protect customer orders.
- Kept inventory and order histories atomic using database transactions, pessimistic row locks, and consistent lock ordering.
- Implemented durable, user-scoped idempotency keys to prevent duplicate orders and stock deductions during retries and concurrent requests.
- Tested authorization, rollback, and concurrency with JUnit/Mockito and PostgreSQL Testcontainers; configured CI build checks and Docker deployment tooling.

Use the four bullets above for a one-page CV. They describe implementation and verification work, without claiming production traffic, measured performance gains, payment processing or test coverage percentages. Check [PORTFOLIO_REVIEW.md](PORTFOLIO_REVIEW.md) for current verification evidence and remaining risks.
