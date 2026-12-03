CREATE TABLE short_urls (
    id           BIGSERIAL     PRIMARY KEY,
    code         VARCHAR(32)   NOT NULL,
    original_url VARCHAR(2048) NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ,
    click_count  BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_short_urls_code UNIQUE (code)
);

-- Supports a future cleanup job that purges expired links.
CREATE INDEX idx_short_urls_expires_at ON short_urls (expires_at) WHERE expires_at IS NOT NULL;
