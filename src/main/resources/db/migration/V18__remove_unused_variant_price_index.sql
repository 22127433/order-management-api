-- Catalog queries aggregate minimum prices per product via idx_variants_product.
-- Their actual EXPLAIN plans do not use this standalone SKU-price index.
-- Avoid maintaining an unused price index on every SKU price update.
DROP INDEX idx_variants_price;
