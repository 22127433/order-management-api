# Portfolio Demo Guide

This is a personal backend project. Demonstrate verified behavior and trade-offs; do not claim payment processing, production traffic or benchmark results.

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

The script prompts for the ADMIN credential and creates a fresh CUSTOMER, two products and two orders through HTTP. Each run leaves its records for inspection. It prints statuses, IDs and assertions, not passwords or JWTs. Use only disposable local data. Swagger is at `http://localhost:8080/swagger-ui/index.html`; production Swagger remains disabled.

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
| 0:30–1:10 | Demo terminal and ownership checks | CUSTOMER creates/reads its orders; ADMIN manages inventory and fulfillment. |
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
