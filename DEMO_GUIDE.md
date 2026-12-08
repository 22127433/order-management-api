# Portfolio Demo Guide

This is a personal full-stack portfolio project. The API-only presentation below is retained for compatibility; use the website flow first. Demonstrate verified behavior and trade-offs; do not claim payment processing, production traffic or benchmark results.

## Website demonstration on Windows

```powershell
.\scripts\init-website.ps1
docker compose -f compose.website.yaml --env-file .env.website up -d --build --wait
.\scripts\seed-website-demo.ps1
```

Open http://localhost:3000. Use your own ADMIN credential when prompted; normal startup does not seed the catalog. Disable/clear one-time bootstrap after the first successful login. The explicit seed script creates three products and six confirmed VND SKUs through HTTP, never through production migrations. Upload photos through ADMIN; no third-party stock photos are bundled.

1. Browse/search in Vietnamese, switch English, choose a color/SKU and note the exact SKU price.
2. Register a CUSTOMER, sign in, save an address and add a SKU to the persisted cart.
3. Place COD checkout. Explain server price/stock checks, 30,000 VND demo shipping and atomic order/cart/history writes.
4. Open owned order details and status history. Show that delivery status and collected COD are separate.
5. Sign in as ADMIN: confirm, ship, deliver, then explicitly record COD collection. Show SKU adjustment/history/reconciliation and availability controls.
6. Explain retry safety using the isolated `scripts/check-website.ps1` test: it replays the original checkout and inventory keys and asserts no second stock change.
7. Recreate containers without deleting volumes; verify catalog and photos remain. Never show browser developer-tool tokens, cookies, password fields or environment contents in a recording.

Use a second CREATED order to demonstrate customer cancellation; the completed order cannot be cancelled. The isolated browser check performs its own safe fixture cleanup; the manual demo intentionally leaves records for inspection.

## Start from a clean checkout on Windows

Prerequisites: Git, JDK 21 and Docker Desktop running Linux containers.

```powershell
git clone https://github.com/22127433/order-management-api.git
cd order-management-api
.\scripts\init-local.ps1
notepad .env
```

Set your own database password. If this is the first startup, enable the optional ADMIN bootstrap and supply your own email/password. Never record the `.env` contents or credentials. Start the API:

```powershell
.\scripts\run-local.ps1
```

After the initial ADMIN exists, disable bootstrap, clear its password from `.env` and restart the API. In another PowerShell window:

```powershell
.\scripts\demo.ps1
```

The legacy API script prompts for the ADMIN credential and creates two administrative compatibility orders through HTTP. It also creates a CUSTOMER to prove that direct creation returns 403 and administrative orders are hidden. These orders intentionally have no shipping/COD records; use the website demo above for CUSTOMER checkout. Each run leaves records for inspection and prints statuses/IDs, not passwords or JWTs. Use only disposable local data. Swagger is at `http://localhost:8080/swagger-ui/index.html`; production Swagger remains disabled.

For an automated fresh/populated-database check without using your local `.env` or credentials:

```powershell
docker build -t order-management-api:portfolio-verification .
.\scripts\check-demo.ps1
```

The checker requires Docker Compose with `!override` support (tested with 2.30.3). It generates its own project, volume and credentials, overrides inherited credential variables, runs the demo twice, and removes only its fixture resources. The normal demo never deletes your local records.

## Suggested recording: three to four minutes

| Time | Show | Explain |
| --- | --- | --- |
| 0:00–0:30 | README architecture and lifecycle | One application/database; CREATED holds deducted stock until fulfillment or cancellation. |
| 0:30–1:10 | Demo terminal and ownership checks | ADMIN creates compatibility orders; CUSTOMER is denied direct creation and cannot read those orders. Website purchases use checkout. |
| 1:10–1:50 | Order retry and inventory retry assertions | Reusing a key returns a stored snapshot without another deduction/movement; conflicting payload returns 409. |
| 1:50–2:30 | Metadata revision, history and reconciliation | Guarded stale edits return 409; stock/history remain atomic; reconciliation never repairs data. |
| 2:30–3:10 | A completed CI run, reports and concurrency test source | Show actual assertions for PostgreSQL lock waiting, rollback and one winning edit. |
| 3:10–4:00 | Limitations and deployment instructions | Explain optional edit tokens, indefinite receipts, basic per-IP throttling and absent payment processing. |

Do not record login response bodies, Authorization headers, browser storage or password prompts. Use terminal output from the demo for authentication steps. If showing Swagger authorization, pause recording, authorize, close the dialog, then resume. Review the recording for secrets before uploading it yourself. No video is automatically created or published by this repository.

## Three implementation stories to rehearse

1. **Overselling:** two requests compete for the final unit; the product lock serializes reads/checks/writes. Inspect `OrderManagementIT` and `OrderService` rather than claiming JVM synchronization solves multi-instance writes.
2. **Uncertain response:** an order/inventory mutation commits but its response is lost. A retained PostgreSQL receipt replays the original result. Failed transactions release the claim; live stalled owners still require timeout/operator handling.
3. **Stale admin edit:** two readers receive the same metadata revision. Guarded PUT checks it under the product lock. The second edit conflicts, while intervening stock changes preserve the edit token and current stock.

## Release checklist

- Run `mvnw.cmd clean verify -Pintegration` and inspect failures, skips and coverage.
- Run the Docker production smoke test and Nginx auth-limit check; these do not prove real-server TLS or load behavior.
- Run the demo against a fresh database and again against the populated database.
- Inspect staged files for credentials, caches, reports and real `.env` files.
- Link the verified commit/CI run and list remaining limitations in release notes.
- Use an annotated release tag and a GitHub release only after verification; never replace an existing tag or force push.
