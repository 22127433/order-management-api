-- Global date-range reports cannot efficiently seek the existing product-first history index.
-- Index only manual entries: order deduction/cancellation entries do not add index tuples.
CREATE INDEX idx_stock_movements_manual_time ON stock_movements(created_at)
    WHERE movement_type IN ('MANUAL_ADJUSTMENT', 'MANUAL_RESTOCK');
