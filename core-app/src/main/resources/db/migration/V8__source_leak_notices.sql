-- Leaks posted anonymously by a channel, or by an account that is not in the monitored group, have
-- no member to alert about. Admins get a notice about the source instead; this table keeps it to
-- one notice per source and kind inside the quiet window (alert-dedup-hours).
CREATE TABLE source_leak_notices (
    external_source_id uuid        NOT NULL REFERENCES external_sources (id),
    notice_kind        text        NOT NULL CHECK (notice_kind IN ('LEAK', 'FAST_COPY')),
    notified_at        timestamptz NOT NULL,
    PRIMARY KEY (external_source_id, notice_kind)
);

DO
$$
DECLARE
    app_role text := '${app_db_user}';
BEGIN
    IF app_role IS NULL OR app_role = '' OR app_role = current_user THEN
        RETURN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        RETURN;
    END IF;
    EXECUTE format(
        'GRANT SELECT, INSERT, UPDATE, DELETE ON source_leak_notices TO %I', app_role);
END
$$;
