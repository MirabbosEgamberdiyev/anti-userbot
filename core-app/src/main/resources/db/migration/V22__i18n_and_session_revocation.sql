-- V22: Multilingual user preferences (uzl / uzc / ru) and server-side JWT session revocation.
-- Non-destructive, append-only migration preserving all V1-V21 data.
-- Rollback strategy: DROP TABLE IF EXISTS revoked_jwt_tokens, user_preferences;

CREATE TABLE IF NOT EXISTS user_preferences (
    telegram_user_id bigint      PRIMARY KEY,
    language_code    text        NOT NULL DEFAULT 'uzl'
                                 CHECK (language_code IN ('uzl', 'uzc', 'ru')),
    updated_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_user_preferences_lang
    ON user_preferences (language_code);

CREATE TABLE IF NOT EXISTS revoked_jwt_tokens (
    jti                text        PRIMARY KEY,
    revoked_by_subject text,
    expires_at         timestamptz NOT NULL,
    revoked_at         timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_revoked_jwt_tokens_expires_at
    ON revoked_jwt_tokens (expires_at);

-- Least-privilege runtime grants for new tables.
DO $$
DECLARE
    app_role text := '${app_db_user}';
BEGIN
    IF app_role IS NOT NULL AND app_role <> '' AND app_role <> current_user
       AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        EXECUTE format(
            'GRANT SELECT, INSERT, UPDATE, DELETE ON user_preferences, revoked_jwt_tokens TO %I',
            app_role);
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON user_preferences, revoked_jwt_tokens TO anti_userbot_app;
    END IF;
END
$$;
