# Portfolio checkpoint — 6 December 2026

This personal monolith demonstrates order/inventory consistency and reproducible testing. It is not a payment platform or a claim of production operating experience.

## Changes

- Added retained PostgreSQL idempotency receipts for ADMIN restock/adjustment, including concurrent requests and rollback/retry.
- Added optional metadata revision checks to reject stale guarded edits without invalidating tokens on stock changes.
- Added ADMIN read-only stock reconciliation with explicit incomplete-history diagnostics and SQL aggregation.
- Added Nginx authentication throttling, safe CI test artifacts, JaCoCo gates, dependency update checks and a repeatable Windows demo.
- Updated compatible dependency maintenance versions and documented remaining Spring advisories.

## Verified locally

- Clean Maven verify: **871 cases**, 0 failures/errors/skips; PostgreSQL Testcontainers included.
- JaCoCo: **98.37% lines, 90.15% branches**; 90%/80% full-suite gates passed.
- Docker builder: **559 unit/MVC cases passed**; production Compose migration/persistence/backup smoke passed.
- TLS proxy rate-limit smoke and HTTP demos on fresh/populated databases passed.

See [README](README.md), [demo guide](DEMO_GUIDE.md), [verification report](IMPROVEMENTS_2026-12-06.md) and [security review](SECURITY_REVIEW.md). GitHub CI has its own per-commit status/artifacts; local evidence alone is not a remote CI result. No video, public deployment or image publication is claimed.

## Compatibility and known limitations

- Flyway V12/V13 are additive; V1–V11 were not edited. Test upgrades cover V1–V12 baselines.
- Unkeyed inventory mutations remain repeatable; replay returns the original snapshot. Retained keys have no cleanup/lease takeover.
- Metadata conflict protection requires expectedMetadataRevision; legacy clients may omit it.
- **Three Spring Framework advisory matches remain.** No corresponding view/SSE/HTML-error usage was found; the affected version/support limitation is recorded, not suppressed or declared fixed. Plan a supported framework upgrade before internet-facing deployment.
- No payment processing, production benchmark, exhaustive concurrency proof, account-based rate limiter or image/OS vulnerability audit is included.
