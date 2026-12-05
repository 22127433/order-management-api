CREATE TABLE inventory_idempotency (
    user_id BIGINT NOT NULL REFERENCES app_users(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(128) COLLATE "C" NOT NULL,
    request_payload TEXT NOT NULL CHECK (length(request_payload) BETWEEN 1 AND 8192),
    product_id BIGINT REFERENCES products(id) ON DELETE RESTRICT,
    response_body TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT inventory_idempotency_key_format CHECK (idempotency_key ~ '^[A-Za-z0-9._:-]{1,128}$'),
    CONSTRAINT inventory_idempotency_completion_pair CHECK ((product_id IS NULL) = (response_body IS NULL)),
    CONSTRAINT inventory_idempotency_response_object CHECK (jsonb_typeof(response_body::jsonb) = 'object')
);

-- Product FK is populated at completion, so missing products still use the service's 404 response.
CREATE INDEX idx_inventory_idempotency_product ON inventory_idempotency(product_id);

CREATE FUNCTION ensure_inventory_idempotency_completed() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE incomplete BOOLEAN;
BEGIN
    EXECUTE format('SELECT EXISTS (SELECT 1 FROM %s WHERE user_id = $1 AND idempotency_key = $2 AND product_id IS NULL)',
                   TG_RELID::regclass)
        INTO incomplete USING NEW.user_id, NEW.idempotency_key;
    IF incomplete THEN
        RAISE EXCEPTION 'Cannot commit an incomplete inventory idempotency reservation' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER inventory_idempotency_completed
    AFTER INSERT OR UPDATE ON inventory_idempotency DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ensure_inventory_idempotency_completed();
