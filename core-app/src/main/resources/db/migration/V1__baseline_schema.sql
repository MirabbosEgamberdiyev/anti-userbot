-- Baseline schema for Anti-Userbot Monitoring Bot
-- Conventions: UUIDv7 PKs (generated in app), snake_case, plural table names,
-- timestamptz (UTC), text + CHECK instead of PG enums, ix_/ux_ indexes.

CREATE TABLE processed_updates (
    update_id   bigint      PRIMARY KEY,
    update_type text        NOT NULL,
    received_at timestamptz NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE members (
    id                uuid        PRIMARY KEY,
    telegram_user_id  bigint      NOT NULL,
    current_username  text,
    first_name        text,
    last_name         text,
    bio               text,
    has_profile_photo boolean     NOT NULL DEFAULT false,
    joined_at         timestamptz,
    membership_status text        NOT NULL CHECK (membership_status IN (
        'MEMBER', 'ADMIN', 'CREATOR', 'LEFT', 'KICKED', 'RESTRICTED', 'UNKNOWN'
    )),
    first_seen_at     timestamptz NOT NULL,
    last_seen_at      timestamptz NOT NULL,
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    version           bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_members_telegram_user_id ON members (telegram_user_id);
CREATE INDEX ix_members_joined_at ON members (joined_at) WHERE joined_at IS NOT NULL;
CREATE INDEX ix_members_status ON members (membership_status);

CREATE TABLE member_username_history (
    id         uuid        PRIMARY KEY,
    member_id  uuid        NOT NULL REFERENCES members (id),
    username   text        NOT NULL,
    seen_from  timestamptz NOT NULL,
    seen_until timestamptz,
    created_at timestamptz NOT NULL
);

CREATE UNIQUE INDEX ux_member_username_history_member_username_seen
    ON member_username_history (member_id, username, seen_from);
CREATE INDEX ix_member_username_history_member_id ON member_username_history (member_id);

CREATE TABLE group_messages (
    id               uuid        PRIMARY KEY,
    chat_id          bigint      NOT NULL,
    message_id       bigint      NOT NULL,
    member_id        uuid        REFERENCES members (id),
    telegram_user_id bigint,
    sender_chat_id   bigint,
    message_type     text        NOT NULL CHECK (message_type IN (
        'PASSENGER_AVAILABLE', 'DRIVER_OFFER', 'PARCEL', 'OTHER'
    )),
    masked_text      text,
    sent_at          timestamptz NOT NULL,
    edited_at        timestamptz,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    version          bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_group_messages_chat_message ON group_messages (chat_id, message_id);
CREATE INDEX ix_group_messages_sent_at ON group_messages (sent_at);
CREATE INDEX ix_group_messages_member_id ON group_messages (member_id) WHERE member_id IS NOT NULL;

CREATE TABLE ad_fingerprints (
    id                   uuid        PRIMARY KEY,
    group_message_id     uuid        NOT NULL REFERENCES group_messages (id),
    member_id            uuid        REFERENCES members (id),
    telegram_user_id     bigint,
    route                text        NOT NULL,
    ad_day               date        NOT NULL,
    passenger_count      integer,
    time_window          text,
    phone_encrypted      bytea,
    phone_hmac           bytea,
    simhash              bigint      NOT NULL,
    normalized_text_hash bytea       NOT NULL,
    created_at           timestamptz NOT NULL
);

CREATE UNIQUE INDEX ux_ad_fingerprints_group_message_id ON ad_fingerprints (group_message_id);
CREATE INDEX ix_ad_fingerprints_phone_hmac ON ad_fingerprints (phone_hmac) WHERE phone_hmac IS NOT NULL;
CREATE INDEX ix_ad_fingerprints_route_day ON ad_fingerprints (route, ad_day);
CREATE INDEX ix_ad_fingerprints_created_at ON ad_fingerprints (created_at);

CREATE TABLE external_sources (
    id               uuid        PRIMARY KEY,
    telegram_chat_id bigint      NOT NULL,
    username         text,
    title            text        NOT NULL,
    source_type      text        NOT NULL CHECK (source_type IN ('GROUP', 'SUPERGROUP', 'CHANNEL')),
    status           text        NOT NULL CHECK (status IN ('ACTIVE', 'PAUSED', 'REMOVED')),
    invite_link      text,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    version          bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_external_sources_telegram_chat_id ON external_sources (telegram_chat_id);
CREATE INDEX ix_external_sources_status ON external_sources (status);

CREATE TABLE external_messages (
    id                       uuid        PRIMARY KEY,
    external_source_id       uuid        NOT NULL REFERENCES external_sources (id),
    source_chat_id           bigint      NOT NULL,
    message_id               bigint      NOT NULL,
    external_author_id       bigint,
    external_author_username text,
    message_link             text,
    message_type             text        NOT NULL CHECK (message_type IN (
        'PASSENGER_AVAILABLE', 'DRIVER_OFFER', 'PARCEL', 'OTHER'
    )),
    masked_text              text,
    route                    text,
    phone_hmac               bytea,
    simhash                  bigint,
    published_at             timestamptz NOT NULL,
    created_at               timestamptz NOT NULL
);

CREATE UNIQUE INDEX ux_external_messages_source_chat_message
    ON external_messages (source_chat_id, message_id);
CREATE INDEX ix_external_messages_published_at ON external_messages (published_at);
CREATE INDEX ix_external_messages_author_id
    ON external_messages (external_author_id) WHERE external_author_id IS NOT NULL;

CREATE TABLE leak_matches (
    id                       uuid             PRIMARY KEY,
    external_message_id      uuid             NOT NULL REFERENCES external_messages (id),
    group_message_id         uuid             NOT NULL REFERENCES group_messages (id),
    external_source_id       uuid             NOT NULL REFERENCES external_sources (id),
    original_member_id       uuid             REFERENCES members (id),
    original_telegram_user_id bigint,
    external_author_id       bigint,
    external_author_username text,
    external_author_in_group boolean          NOT NULL DEFAULT false,
    similarity_score         double precision NOT NULL,
    phone_matched            boolean          NOT NULL DEFAULT false,
    route_matched            boolean          NOT NULL DEFAULT false,
    delay_seconds            bigint           NOT NULL,
    match_reason             text             NOT NULL,
    created_at               timestamptz      NOT NULL
);

CREATE UNIQUE INDEX ux_leak_matches_ext_group_msg
    ON leak_matches (external_message_id, group_message_id);
CREATE INDEX ix_leak_matches_ext_author
    ON leak_matches (external_author_id, created_at) WHERE external_author_id IS NOT NULL;
CREATE INDEX ix_leak_matches_source_created
    ON leak_matches (external_source_id, created_at);

CREATE TABLE evidence (
    id            uuid        PRIMARY KEY,
    member_id     uuid        NOT NULL REFERENCES members (id),
    signal_code   text        NOT NULL CHECK (signal_code IN ('A1', 'A2', 'A3', 'B1', 'B2', 'C1', 'C2')),
    occurred_at   timestamptz NOT NULL,
    external_link text,
    summary       text        NOT NULL,
    details       jsonb       NOT NULL,
    dedup_key     text        NOT NULL,
    created_at    timestamptz NOT NULL
);

CREATE UNIQUE INDEX ux_evidence_member_signal_dedup
    ON evidence (member_id, signal_code, dedup_key);
CREATE INDEX ix_evidence_member_occurred ON evidence (member_id, occurred_at DESC);
CREATE INDEX ix_evidence_created_at ON evidence (created_at);

CREATE TABLE risk_assessments (
    id          uuid        PRIMARY KEY,
    member_id   uuid        NOT NULL REFERENCES members (id),
    risk_level  text        NOT NULL CHECK (risk_level IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    risk_score  integer     NOT NULL,
    explanation text        NOT NULL,
    is_current  boolean     NOT NULL DEFAULT true,
    assessed_at timestamptz NOT NULL,
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL,
    version     bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_risk_assessments_current_member
    ON risk_assessments (member_id) WHERE is_current = true;
CREATE INDEX ix_risk_assessments_level_current
    ON risk_assessments (risk_level, assessed_at DESC) WHERE is_current = true;

CREATE TABLE admin_alerts (
    id                  uuid        PRIMARY KEY,
    member_id           uuid        NOT NULL REFERENCES members (id),
    alert_window        bigint      NOT NULL,
    window_expires_at   timestamptz NOT NULL,
    risk_level          text        NOT NULL CHECK (risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL')),
    risk_score          integer     NOT NULL,
    admin_chat_id       bigint      NOT NULL,
    telegram_message_id bigint,
    delivery_status     text        NOT NULL CHECK (delivery_status IN ('PENDING', 'SENT', 'FAILED', 'SUPPRESSED')),
    resolution_status   text        NOT NULL CHECK (resolution_status IN (
        'OPEN', 'BANNED', 'WATCHING', 'FALSE_POSITIVE', 'UNBANNED'
    )),
    watch_until         timestamptz,
    rendered_text       text        NOT NULL,
    retry_count         integer     NOT NULL DEFAULT 0,
    next_retry_at       timestamptz,
    last_error          text,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    version             bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_admin_alerts_member_window
    ON admin_alerts (member_id, alert_window);
CREATE INDEX ix_admin_alerts_active_window
    ON admin_alerts (member_id, window_expires_at DESC);
CREATE INDEX ix_admin_alerts_delivery_retry
    ON admin_alerts (delivery_status, next_retry_at)
    WHERE delivery_status IN ('PENDING', 'FAILED');

CREATE TABLE moderation_decisions (
    id                    uuid        PRIMARY KEY,
    member_id             uuid        NOT NULL REFERENCES members (id),
    admin_alert_id        uuid        REFERENCES admin_alerts (id),
    decision_type         text        NOT NULL CHECK (decision_type IN ('BAN', 'UNBAN', 'WATCH', 'FALSE_POSITIVE')),
    decided_by_telegram_id bigint,
    decided_by_actor      text        NOT NULL,
    reason                text,
    is_active_ban         boolean     NOT NULL DEFAULT false,
    unban_available_until timestamptz,
    decided_at            timestamptz NOT NULL,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL,
    version               bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_moderation_decisions_active_ban
    ON moderation_decisions (member_id) WHERE is_active_ban = true;
CREATE INDEX ix_moderation_decisions_member_decided
    ON moderation_decisions (member_id, decided_at DESC);

CREATE TABLE whitelist (
    id             uuid        PRIMARY KEY,
    member_id      uuid        NOT NULL REFERENCES members (id),
    added_by_actor text        NOT NULL,
    reason         text        NOT NULL,
    active         boolean     NOT NULL DEFAULT true,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    version        bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_whitelist_member_id ON whitelist (member_id);

CREATE TABLE admin_audit_log (
    id                       uuid        PRIMARY KEY,
    actor_telegram_id        bigint,
    actor_username           text,
    actor_role               text        NOT NULL,
    action                   text        NOT NULL,
    target_member_id         uuid        REFERENCES members (id),
    target_telegram_user_id  bigint,
    details                  jsonb       NOT NULL,
    trace_id                 text,
    occurred_at              timestamptz NOT NULL,
    created_at               timestamptz NOT NULL
);

CREATE INDEX ix_admin_audit_log_occurred_at ON admin_audit_log (occurred_at DESC);
CREATE INDEX ix_admin_audit_log_target_member ON admin_audit_log (target_member_id) WHERE target_member_id IS NOT NULL;

CREATE TABLE settings (
    id            uuid        PRIMARY KEY,
    setting_key   text        NOT NULL,
    setting_value jsonb       NOT NULL,
    description   text        NOT NULL,
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    version       bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_settings_key ON settings (setting_key);

CREATE TABLE worker_heartbeats (
    id                   uuid        PRIMARY KEY,
    worker_id            text        NOT NULL,
    last_heartbeat_at    timestamptz NOT NULL,
    active_sources_count integer     NOT NULL DEFAULT 0,
    status               text        NOT NULL CHECK (status IN ('UP', 'DOWN', 'AUTH_REQUIRED', 'DEGRADED')),
    down_alert_sent_at   timestamptz,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    version              bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_worker_heartbeats_worker_id ON worker_heartbeats (worker_id);

CREATE TABLE outbox_tasks (
    id           uuid        PRIMARY KEY,
    task_type    text        NOT NULL,
    aggregate_id uuid        NOT NULL,
    payload      jsonb       NOT NULL,
    status       text        NOT NULL CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    attempts     integer     NOT NULL DEFAULT 0,
    available_at timestamptz NOT NULL,
    last_error   text,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    version      bigint      NOT NULL DEFAULT 0
);

CREATE INDEX ix_outbox_tasks_status_available
    ON outbox_tasks (status, available_at)
    WHERE status IN ('PENDING', 'PROCESSING');
