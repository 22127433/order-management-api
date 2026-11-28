-- Existing human-attributed events remain USER; do not manufacture system accounts.
ALTER TABLE order_status_history ADD COLUMN actor_type VARCHAR(10) NOT NULL DEFAULT 'USER';
ALTER TABLE order_status_history ALTER COLUMN performed_by_id DROP NOT NULL;
ALTER TABLE order_status_history ADD CONSTRAINT ck_order_status_history_actor CHECK (
    (actor_type = 'USER' AND performed_by_id IS NOT NULL)
    OR (actor_type = 'SYSTEM' AND performed_by_id IS NULL
        AND previous_status IS NOT NULL AND previous_status = 'CREATED' AND new_status = 'CANCELLED'
        AND reason IS NOT NULL)
);

-- Only unconfirmed orders are candidates; supports cutoff, keyset and batch ordering.
CREATE INDEX idx_orders_expiration ON customer_orders(created_at, id) WHERE status = 'CREATED';
