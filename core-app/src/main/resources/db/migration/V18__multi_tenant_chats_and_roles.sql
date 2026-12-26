-- V18: Multi-tenant monitored chats (groups & channels), client role assignments,
-- admin member notes, full moderation actions (MUTE/UNMUTE/KICK), and tenant scoping.

CREATE TABLE monitored_chats (
    id                       uuid        PRIMARY KEY,
    telegram_chat_id         bigint      NOT NULL UNIQUE CHECK (telegram_chat_id < 0),
    chat_type                text        NOT NULL CHECK (chat_type IN ('GROUP', 'SUPERGROUP', 'CHANNEL')),
    title                    text        NOT NULL,
    username                 text,
    status                   text        NOT NULL CHECK (status IN (
        'PENDING_APPROVAL', 'ACTIVE', 'PAUSED', 'REJECTED', 'UNLINKED'
    )),
    requested_by_telegram_id bigint,
    requested_by_username    text,
    requested_by_name        text,
    approved_by_telegram_id  bigint,
    approved_at              timestamptz,
    rejected_until           timestamptz,
    alert_chat_id            bigint,
    bot_is_admin             boolean     NOT NULL DEFAULT false,
    bot_can_ban              boolean     NOT NULL DEFAULT false,
    created_at               timestamptz NOT NULL,
    updated_at               timestamptz NOT NULL,
    version                  bigint      NOT NULL DEFAULT 0
);

CREATE INDEX ix_monitored_chats_status
    ON monitored_chats (status, updated_at DESC);

CREATE TABLE client_chat_roles (
    id                     uuid        PRIMARY KEY,
    monitored_chat_id      uuid        NOT NULL REFERENCES monitored_chats (id),
    telegram_user_id       bigint      NOT NULL,
    telegram_username      text,
    display_name           text,
    role                   text        NOT NULL CHECK (role IN ('CLIENT_ADMIN', 'CLIENT_VIEWER')),
    status                 text        NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    granted_by_telegram_id bigint      NOT NULL,
    expires_at             timestamptz,
    created_at             timestamptz NOT NULL,
    updated_at             timestamptz NOT NULL,
    version                bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_client_chat_roles_chat_user
    ON client_chat_roles (monitored_chat_id, telegram_user_id);

CREATE INDEX ix_client_chat_roles_user_active
    ON client_chat_roles (telegram_user_id, status)
    WHERE status = 'ACTIVE';

CREATE TABLE member_notes (
    id                  uuid        PRIMARY KEY,
    monitored_chat_id   uuid        NOT NULL REFERENCES monitored_chats (id),
    member_id           uuid        NOT NULL REFERENCES members (id),
    author_telegram_id  bigint,
    author_display_name text        NOT NULL,
    note_text           text        NOT NULL CHECK (char_length(note_text) BETWEEN 1 AND 500),
    created_at          timestamptz NOT NULL
);

CREATE INDEX ix_member_notes_chat_member
    ON member_notes (monitored_chat_id, member_id, created_at DESC);

-- Allow CLIENT_ADMIN and CLIENT_VIEWER one-time web login codes.
DO $$
DECLARE
    con_name text;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    WHERE c.conrelid = 'admin_login_codes'::regclass
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%role%';
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE admin_login_codes DROP CONSTRAINT %I', con_name);
    END IF;
    ALTER TABLE admin_login_codes
        ADD CONSTRAINT chk_admin_login_codes_role
        CHECK (role IN ('OWNER', 'ADMIN', 'VIEWER', 'CLIENT_ADMIN', 'CLIENT_VIEWER'));
END
$$;

-- Tenant-scoped members + message count & mute expiration.
ALTER TABLE members
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id),
    ADD COLUMN message_count     integer NOT NULL DEFAULT 0,
    ADD COLUMN muted_until       timestamptz;

DROP INDEX IF EXISTS ux_members_telegram_user_id;

CREATE UNIQUE INDEX ux_members_chat_telegram_user
    ON members (monitored_chat_id, telegram_user_id)
    WHERE monitored_chat_id IS NOT NULL;

CREATE UNIQUE INDEX ux_members_legacy_telegram_user
    ON members (telegram_user_id)
    WHERE monitored_chat_id IS NULL;

CREATE INDEX ix_members_telegram_user_id
    ON members (telegram_user_id);

CREATE INDEX ix_members_chat_status_seen
    ON members (monitored_chat_id, membership_status, last_seen_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

CREATE INDEX ix_members_chat_joined
    ON members (monitored_chat_id, joined_at DESC)
    WHERE monitored_chat_id IS NOT NULL AND joined_at IS NOT NULL;

CREATE INDEX ix_members_chat_seen
    ON members (monitored_chat_id, last_seen_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

-- Tenant scoping on domain tables.
ALTER TABLE group_messages
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);
CREATE INDEX ix_group_messages_chat_sent
    ON group_messages (monitored_chat_id, sent_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

ALTER TABLE ad_fingerprints
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);
CREATE INDEX ix_ad_fingerprints_chat_created
    ON ad_fingerprints (monitored_chat_id, created_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

ALTER TABLE risk_assessments
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);
CREATE INDEX ix_risk_assessments_chat_level_current
    ON risk_assessments (monitored_chat_id, risk_level, assessed_at DESC)
    WHERE is_current = true AND monitored_chat_id IS NOT NULL;

-- DDL only (append-only trigger forbids row UPDATE, not ADD COLUMN).
ALTER TABLE evidence
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);
CREATE INDEX ix_evidence_chat_member_occurred
    ON evidence (monitored_chat_id, member_id, occurred_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

ALTER TABLE admin_alerts
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);
CREATE INDEX ix_admin_alerts_chat_created
    ON admin_alerts (monitored_chat_id, created_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

ALTER TABLE moderation_decisions
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id),
    ADD COLUMN duration_hours    integer;
CREATE INDEX ix_moderation_decisions_chat_type_decided
    ON moderation_decisions (monitored_chat_id, decision_type, decided_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

-- Expand moderation_decisions.decision_type to include MUTE, UNMUTE, KICK.
DO $$
DECLARE
    con_name text;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    WHERE c.conrelid = 'moderation_decisions'::regclass
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%decision_type%';
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE moderation_decisions DROP CONSTRAINT %I', con_name);
    END IF;
    ALTER TABLE moderation_decisions
        ADD CONSTRAINT chk_moderation_decisions_type
        CHECK (decision_type IN ('BAN', 'UNBAN', 'MUTE', 'UNMUTE', 'KICK', 'WATCH', 'FALSE_POSITIVE'));
END
$$;

ALTER TABLE whitelist
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);
CREATE INDEX ix_whitelist_chat_active
    ON whitelist (monitored_chat_id, active)
    WHERE monitored_chat_id IS NOT NULL;

-- External sources: NULL monitored_chat_id = global platform source, NOT NULL = tenant-owned source.
ALTER TABLE external_sources
    ADD COLUMN monitored_chat_id uuid REFERENCES monitored_chats (id);

DROP INDEX IF EXISTS ux_external_sources_telegram_chat_id;

CREATE UNIQUE INDEX ux_external_sources_global_chat
    ON external_sources (telegram_chat_id)
    WHERE monitored_chat_id IS NULL;

CREATE UNIQUE INDEX ux_external_sources_tenant_chat
    ON external_sources (monitored_chat_id, telegram_chat_id)
    WHERE monitored_chat_id IS NOT NULL;

CREATE INDEX ix_external_sources_tenant
    ON external_sources (monitored_chat_id, status)
    WHERE monitored_chat_id IS NOT NULL;

-- Audit log remains append-only; nullable monitored_chat_id tags tenant actions going forward.
ALTER TABLE admin_audit_log
    ADD COLUMN monitored_chat_id uuid;
CREATE INDEX ix_admin_audit_log_chat_occurred
    ON admin_audit_log (monitored_chat_id, occurred_at DESC)
    WHERE monitored_chat_id IS NOT NULL;

-- Backfill existing linked group (if present in bot_runtime_state) into monitored_chats
-- and link existing non-append-only rows so no historical data is lost.
DO $$
DECLARE
    state_json    jsonb;
    legacy_chat   bigint;
    legacy_title  text;
    legacy_active boolean;
    default_id    uuid := '01900000-0000-7000-8000-000000000001'::uuid;
BEGIN
    SELECT state_value INTO state_json
    FROM bot_runtime_state
    WHERE state_key = 'telegram.monitored_group';

    IF state_json IS NOT NULL THEN
        legacy_chat := (state_json ->> 'chatId')::bigint;
        legacy_title := COALESCE(NULLIF(state_json ->> 'title', ''), 'Kuzatilayotgan guruh');
        legacy_active := COALESCE((state_json ->> 'active')::boolean, true);

        IF legacy_chat IS NOT NULL AND legacy_chat < 0 THEN
            INSERT INTO monitored_chats (
                id, telegram_chat_id, chat_type, title, status,
                bot_is_admin, bot_can_ban, created_at, updated_at, version
            ) VALUES (
                default_id,
                legacy_chat,
                CASE WHEN legacy_chat <= -1000000000000 THEN 'SUPERGROUP' ELSE 'GROUP' END,
                legacy_title,
                CASE WHEN legacy_active THEN 'ACTIVE' ELSE 'UNLINKED' END,
                true, true, now(), now(), 0
            )
            ON CONFLICT (telegram_chat_id) DO NOTHING;

            SELECT id INTO default_id FROM monitored_chats WHERE telegram_chat_id = legacy_chat;

            UPDATE members SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
            UPDATE group_messages SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
            UPDATE ad_fingerprints SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
            UPDATE risk_assessments SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
            UPDATE admin_alerts SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
            UPDATE moderation_decisions SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
            UPDATE whitelist SET monitored_chat_id = default_id WHERE monitored_chat_id IS NULL;
        END IF;
    END IF;
END
$$;

-- Least-privilege runtime grants for new tables.
DO $$
DECLARE
    app_role text := '${app_db_user}';
BEGIN
    IF app_role IS NOT NULL AND app_role <> '' AND app_role <> current_user
       AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        EXECUTE format(
            'GRANT SELECT, INSERT, UPDATE, DELETE ON monitored_chats, client_chat_roles, member_notes TO %I',
            app_role);
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON monitored_chats, client_chat_roles, member_notes TO anti_userbot_app;
    END IF;
END
$$;
