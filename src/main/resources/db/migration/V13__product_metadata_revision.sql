-- An edit token only: inventory and availability writes do not invalidate metadata edits.
ALTER TABLE products ADD COLUMN metadata_revision BIGINT NOT NULL DEFAULT 0 CHECK (metadata_revision >= 0);
