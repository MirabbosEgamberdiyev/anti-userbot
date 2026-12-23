CREATE TABLE api_idempotency_keys (
    idempotency_key text        PRIMARY KEY,
    http_method     text        NOT NULL,
    request_path    text        NOT NULL,
    response_status integer     NOT NULL,
    response_body   jsonb       NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_api_idempotency_keys_created_at ON api_idempotency_keys (created_at);
