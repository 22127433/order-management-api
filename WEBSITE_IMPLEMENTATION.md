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
