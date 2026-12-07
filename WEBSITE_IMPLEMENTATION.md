# Storefront implementation evidence

This document tracks the website expansion separately from the historical API-only release.

## Catalog and SKU foundation

- V14 moves price/stock to `product_variants`, backfills one default SKU per old Product and preserves order/item/movement references. Historical currency remains unknown.
- V15 introduces image metadata. File upload is implemented in the next step.
- Product-level inventory endpoints remain compatibility operations for single-SKU products; multi-SKU operations must select a variant.
- Public `/api/catalog/products` uses active, VND-confirmed variants; `/api/categories` supports `lang=vi|en`. Existing `/api/products` remains the legacy catalog contract.
- Option combinations and SKU codes are unique; opening and order movements are unique per variant.
- Focused verification: 63 unit tests and 2 PostgreSQL tests passed using Maven Wrapper `verify -Pintegration -Dtest=ProductVariantTest,OrderServiceTest,StockMovementTest -Dit.test=CatalogVariantIT -Dcoverage.skip=true -Ddebug=false` on 2026-12-07. Coverage gate was intentionally skipped for this focused run; full regression verification is still pending.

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
- Focused Maven verification passed 46 unit cases and 7 PostgreSQL cases, including two concurrent keyed checkouts, injected COD failure rollback, snapshots, authorization, stale carts and SKU adjustment receipts. Full regression/coverage verification remains pending.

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
