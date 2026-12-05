# Repository Guidelines

## Project Structure & Module Organization

This Java 21 / Spring Boot monolith uses Maven. Source lives in `src/main/java/com/example/ordermanagement/`, grouped into `auth`, `security`, `product`, `order`, `inventory`, `report`, `observability`, `common`, and `config`. Keep controllers, services, repositories, entities, and DTOs within feature packages.

Configuration and Flyway migrations live in `src/main/resources/`. Tests mirror application packages under `src/test/java/`, with `web`, `integration`, and `support` directories. `scripts/` contains developer tools; `deploy/` contains PostgreSQL/Nginx configuration. See `requests.http` for examples and `DEPLOYMENT.md` for deployment.

## Build, Test, and Development Commands

Use the Maven Wrapper with JDK 21:

- `./mvnw clean package`: compile, run unit/MVC tests, and package the executable JAR.
- `./mvnw test`: run unit, MVC, and security tests without Docker.
- `./mvnw verify -Pintegration`: additionally run PostgreSQL Testcontainers integration tests; Docker must be available.
- `docker compose up -d --wait postgres`: start the local database.
- `docker compose --profile app up -d --build --wait`: run both API and database.

On Windows, substitute `.\mvnw.cmd` for `./mvnw`. Run `.\scripts\init-local.ps1`, configure the ignored `.env`, then `.\scripts\run-local.ps1`. Maven alone does not load `.env`.

## Coding Style & Naming Conventions

Use four-space indentation, `UpperCamelCase` classes, `lowerCamelCase` methods/fields, and lowercase packages. Follow existing formatting; no formatter or lint plugin is configured. Use constructor injection, validated request DTOs, DTO responses, and existing exception handling. Do not introduce Lombok. Use `BigDecimal` for monetary values.

## Transaction & Database Rules

Keep stock changes and their histories atomic. Preserve pessimistic locks: existing order first, then products in ascending ID order. Preserve ownership checks and user-scoped idempotency. Add new `V<N>__description.sql` migrations; never edit applied migrations.

## Testing Guidelines

Use JUnit 5, Mockito, AssertJ, MockMvc, and PostgreSQL Testcontainers. Name unit/MVC classes `*Test` and integration classes `*IT`; use descriptive method names. Cover changed validation, authorization, rollback, and concurrency behavior. Mock repository tests cannot prove database locking. The integration profile requires 90% line/80% branch coverage. Report actual commands and results, including unavailable checks.

## Commit & Pull Request Guidelines

History uses prefixes such as `feat:`, `refactor:`, `build:`, and `docs:` followed by concise imperative descriptions. Keep commits focused. PRs should explain behavior changes, validation performed, migration implications, and related issues when applicable. Update README, OpenAPI, and HTTP examples when contracts change. CI verifies tests and Docker tooling.

## Security & Configuration

Never commit real credentials, tokens, `.env`, build output, or IDE caches. Keep `.env.example` safe. Never log secrets or request bodies. Production Swagger is disabled; preserve management endpoint restrictions.
