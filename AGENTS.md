# Repository Guidelines

## Project Structure & Module Organization

This repository contains a Java 21/Spring Boot monolith and a React/TypeScript storefront. Backend feature packages live under `src/main/java/com/example/ordermanagement/`; tests mirror them under `src/test/java/`, including `web`, `integration`, and shared `support` fixtures. Configuration and versioned Flyway SQL live in `src/main/resources/`.

Frontend routes/layouts live in `frontend/src/App.tsx`; `main.tsx` starts providers. Use focused pages under `pages/`, `pages/customer/`, and `pages/admin/`. API/auth clients, localization, and shared components remain in `frontend/src/`; browser tests are in `frontend/e2e/`. `scripts/` contains local/demo/verification tools; `deploy/` contains PostgreSQL and HTTPS examples. Read README and WEBSITE_IMPLEMENTATION before making contract changes.

## Build, Test, and Development Commands

- `./mvnw clean test`: backend unit, MVC, and security tests.
- `./mvnw clean verify -Pintegration`: PostgreSQL Testcontainers tests and coverage gates; requires Docker.
- `npm --prefix frontend ci`: install the locked frontend dependencies.
- `npm --prefix frontend run dev`: Vite development server with same-origin API proxy.
- `npm --prefix frontend run format:check`, `run lint`, `test`, and `run build`: formatting, lint, component tests, and TypeScript/production build.
- `docker compose -f compose.website.yaml --env-file .env.website up -d --build --wait`: complete local website after `scripts/init-website.ps1`.
- `scripts/check-website.ps1`: isolated browser workflow and persistence verification.

On Windows use `.\mvnw.cmd` and `npm.cmd`. Maven alone does not load `.env`.

## Coding Style & Naming Conventions

Use four-space Java indentation, constructor injection, validated DTOs, feature packages, and BigDecimal money; no Lombok. Frontend uses two-space Prettier formatting, TypeScript, and PascalCase components. Java has no enforced formatter. Keep existing error responses and database pagination patterns.

## Transaction & Database Rules

SKU owns price/stock. Preserve transaction boundaries and lock order: existing Order, ascending Products, ascending SKUs; checkout claims its receipt before Cart. Keep stock/order/cart/COD/history/receipt writes atomic. Never edit applied migrations. Preserve unknown legacy currency and principal-derived ownership.

## Testing Guidelines

Use JUnit 5/Mockito/MockMvc (`*Test`) and real PostgreSQL Testcontainers (`*IT`). Integration coverage requires 90% lines/80% branches. Vitest/Testing Library cover components; Playwright covers browser flows. Mock tests cannot prove locking. Report actual failures/skips and run relevant authorization, rollback, and concurrency tests.

## Commit, PR & Security Guidelines

History uses `feat:`, `fix:`, `refactor:`, `build:`, and `docs:`. Keep commits focused; describe tests, API/migration impact, and limitations in PRs. Update README/OpenAPI/HTTP examples for contract changes. Never commit real credentials, cookies/tokens, `.env*`, uploads, build output, or IDE caches; only `.env.example` is versioned. Never log bodies/secrets. Preserve CSRF and management endpoint restrictions.
