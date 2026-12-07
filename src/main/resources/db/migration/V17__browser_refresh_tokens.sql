CREATE TABLE refresh_tokens (
    id UUID PRIMARY KEY, user_id BIGINT NOT NULL REFERENCES app_users(id),
    token_hash VARCHAR(64) NOT NULL UNIQUE, family_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL, used_at TIMESTAMPTZ, revoked BOOLEAN NOT NULL DEFAULT false
);
CREATE INDEX idx_refresh_family ON refresh_tokens(family_id);
CREATE INDEX idx_refresh_expiration ON refresh_tokens(expires_at);
