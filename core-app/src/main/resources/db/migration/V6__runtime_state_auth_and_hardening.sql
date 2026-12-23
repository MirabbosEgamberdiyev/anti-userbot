-- V6: runtime bot state (polling offset, linked group), one-time admin login codes,
-- A3 exact-copy / forward evidence columns, worker status detail, retention indexes,
-- DB-level append-only guard and placeholder-based grants for the runtime role.
--
-- Placeholder ${app_db_user} comes from spring.flyway.placeholders.app_db_user (APP_DB_USER).

CREATE TABLE bot_runtime_state (
    state_key   text        PRIMARY KEY,
    state_value jsonb       NOT NULL,
    updated_at  timestamptz NOT NULL,
    version     bigint      NOT NULL DEFAULT 0
);

CREATE TABLE admin_login_codes (
    code_hash        bytea       PRIMARY KEY,
    telegram_user_id bigint      NOT NULL,
    role             text        NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'VIEWER')),
    expires_at       timestamptz NOT NULL,
    used_at          timestamptz,
    created_at       timestamptz NOT NULL
);

CREATE INDEX ix_admin_login_codes_expires_at ON admin_login_codes (expires_at);

-- A3: verbatim copies and forwards of a group ad.
ALTER TABLE external_messages
    ADD COLUMN normalized_text_hash   bytea,
    ADD COLUMN forward_origin_user_id bigint,
    ADD COLUMN forward_origin_chat_id bigint,
    ADD COLUMN edited_at              timestamptz;

ALTER TABLE leak_matches
    ADD COLUMN exact_copy         boolean NOT NULL DEFAULT false,
    ADD COLUMN forwarded_original boolean NOT NULL DEFAULT false;

CREATE INDEX ix_ad_fingerprints_text_hash_created
    ON ad_fingerprints (normalized_text_hash, created_at);

-- Worker status transitions (AUTH_REQUIRED / DEGRADED alerts).
ALTER TABLE worker_heartbeats
    ADD COLUMN auth_state        text,
    ADD COLUMN status_detail     text,
    ADD COLUMN status_changed_at timestamptz,
    ADD COLUMN alerted_status    text;

-- Retention of finished outbox tasks and stale risk assessments.
CREATE INDEX ix_outbox_tasks_finished_updated
    ON outbox_tasks (updated_at)
    WHERE status IN ('COMPLETED', 'FAILED');

CREATE INDEX ix_outbox_tasks_processing_updated
    ON outbox_tasks (updated_at)
    WHERE status = 'PROCESSING';

CREATE INDEX ix_processed_updates_received_at ON processed_updates (received_at);

-- Append-only guard. Privileges already forbid UPDATE/DELETE for the runtime role; the trigger
-- also stops the owner role and any future grant mistakes. TRUNCATE is intentionally not covered
-- (only the owner can truncate; used by integration tests and disaster recovery).
CREATE FUNCTION forbid_append_only_mutation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' AND current_setting('anti_userbot.append_only_purge', true) = 'on' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Table % is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'insufficient_privilege';
END
$$;

CREATE TRIGGER trg_evidence_append_only
    BEFORE UPDATE OR DELETE ON evidence
    FOR EACH ROW EXECUTE FUNCTION forbid_append_only_mutation();

CREATE TRIGGER trg_admin_audit_log_append_only
    BEFORE UPDATE OR DELETE ON admin_audit_log
    FOR EACH ROW EXECUTE FUNCTION forbid_append_only_mutation();

-- Retention purge of evidence: the only way to delete evidence rows. Runs with the owner's
-- privileges, enables the purge flag only for its own transaction and returns the row count.
CREATE FUNCTION purge_expired_evidence(cutoff timestamptz) RETURNS integer
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS
$$
DECLARE
    deleted integer;
BEGIN
    IF cutoff > now() - interval '30 days' THEN
        RAISE EXCEPTION 'Evidence retention cutoff must be at least 30 days in the past';
    END IF;
    PERFORM set_config('anti_userbot.append_only_purge', 'on', true);
    DELETE FROM evidence WHERE created_at < cutoff;
    GET DIAGNOSTICS deleted = ROW_COUNT;
    PERFORM set_config('anti_userbot.append_only_purge', 'off', true);
    RETURN deleted;
END
$$;

REVOKE ALL ON FUNCTION purge_expired_evidence(timestamptz) FROM PUBLIC;

-- Grants for the runtime role named by APP_DB_USER (V4 hard-coded 'anti_userbot_app').
-- Skipped when the role does not exist or when the application connects as the owner.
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

    EXECUTE format('GRANT USAGE ON SCHEMA public TO %I', app_role);
    EXECUTE format(
        'GRANT SELECT, INSERT, UPDATE, DELETE ON processed_updates, members, '
            || 'member_username_history, group_messages, ad_fingerprints, external_sources, '
            || 'external_messages, leak_matches, risk_assessments, admin_alerts, '
            || 'moderation_decisions, whitelist, settings, worker_heartbeats, outbox_tasks, '
            || 'api_idempotency_keys, bot_runtime_state, admin_login_codes TO %I',
        app_role);
    EXECUTE format('REVOKE ALL ON evidence, admin_audit_log FROM %I', app_role);
    EXECUTE format('GRANT SELECT, INSERT ON evidence, admin_audit_log TO %I', app_role);
    EXECUTE format('GRANT EXECUTE ON FUNCTION purge_expired_evidence(timestamptz) TO %I', app_role);
END
$$;
