-- V23: Real persisted Premium/Audit requests, Subscriptions lifecycle, and append-only Detection Feedback.
-- Non-destructive migration preserving all V1-V22 data.
-- Rollback strategy: DROP TABLE IF EXISTS detection_feedback, subscriptions, premium_requests;

CREATE TABLE IF NOT EXISTS premium_requests (
    id                      uuid        PRIMARY KEY,
    requester_telegram_id   bigint      NOT NULL,
    requester_username      text,
    requester_display_name  text,
    monitored_chat_id       uuid        REFERENCES monitored_chats(id) ON DELETE SET NULL,
    request_type            text        NOT NULL
                                        CHECK (request_type IN ('PREMIUM', 'AUDIT')),
    plan_code               text        NOT NULL DEFAULT 'PREMIUM_MONTHLY'
                                        CHECK (plan_code IN ('PREMIUM_MONTHLY', 'PREMIUM_QUARTERLY', 'CUSTOM_AUDIT')),
    status                  text        NOT NULL DEFAULT 'PENDING'
                                        CHECK (status IN ('PENDING', 'UNDER_REVIEW', 'APPROVED', 'REJECTED', 'CANCELLED')),
    notes                   text,
    reviewed_by_telegram_id bigint,
    review_note             text,
    reviewed_at             timestamptz,
    created_at              timestamptz NOT NULL DEFAULT now(),
    updated_at              timestamptz NOT NULL DEFAULT now(),
    version                 integer     NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS ix_premium_requests_status_created
    ON premium_requests (status, created_at DESC);

CREATE INDEX IF NOT EXISTS ix_premium_requests_requester
    ON premium_requests (requester_telegram_id, created_at DESC);

-- Prevent concurrent duplicate open requests of the same type by the same user.
CREATE UNIQUE INDEX IF NOT EXISTS ux_premium_requests_open_per_user_type
    ON premium_requests (requester_telegram_id, request_type)
    WHERE status IN ('PENDING', 'UNDER_REVIEW');

CREATE TABLE IF NOT EXISTS subscriptions (
    id                       uuid        PRIMARY KEY,
    monitored_chat_id        uuid        REFERENCES monitored_chats(id) ON DELETE SET NULL,
    owner_telegram_id        bigint      NOT NULL,
    owner_username           text,
    source_request_id        uuid        UNIQUE REFERENCES premium_requests(id) ON DELETE SET NULL,
    plan_code                text        NOT NULL DEFAULT 'PREMIUM_MONTHLY'
                                         CHECK (plan_code IN ('FREE', 'PREMIUM_MONTHLY', 'PREMIUM_QUARTERLY', 'CUSTOM_AUDIT')),
    status                   text        NOT NULL DEFAULT 'PENDING_PAYMENT'
                                         CHECK (status IN ('PENDING_PAYMENT', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'CANCELLED')),
    starts_at                timestamptz,
    ends_at                  timestamptz,
    activated_by_telegram_id bigint,
    notes                    text,
    created_at               timestamptz NOT NULL DEFAULT now(),
    updated_at               timestamptz NOT NULL DEFAULT now(),
    version                  integer     NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS ix_subscriptions_owner_status
    ON subscriptions (owner_telegram_id, status, ends_at DESC);

CREATE INDEX IF NOT EXISTS ix_subscriptions_chat_status
    ON subscriptions (monitored_chat_id, status, ends_at DESC);

CREATE INDEX IF NOT EXISTS ix_subscriptions_active_ends_at
    ON subscriptions (ends_at)
    WHERE status = 'ACTIVE';

CREATE TABLE IF NOT EXISTS detection_feedback (
    id                    uuid        PRIMARY KEY,
    monitored_chat_id     uuid        NOT NULL REFERENCES monitored_chats(id) ON DELETE CASCADE,
    member_id             uuid        NOT NULL REFERENCES members(id) ON DELETE CASCADE,
    telegram_user_id      bigint      NOT NULL,
    risk_level_at_review  text        NOT NULL DEFAULT 'LOW',
    risk_score_at_review  integer     NOT NULL DEFAULT 0,
    verdict               text        NOT NULL
                                      CHECK (verdict IN ('CONFIRMED_SUSPICIOUS', 'FALSE_POSITIVE', 'NEEDS_REVIEW', 'INSUFFICIENT_EVIDENCE')),
    reviewer_telegram_id  bigint,
    reviewer_name         text,
    reviewer_role         text        NOT NULL,
    note                  text,
    created_at            timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_detection_feedback_chat_member
    ON detection_feedback (monitored_chat_id, member_id, created_at DESC);

CREATE INDEX IF NOT EXISTS ix_detection_feedback_chat_verdict
    ON detection_feedback (monitored_chat_id, verdict, created_at DESC);

-- Least-privilege runtime grants:
-- * premium_requests & subscriptions: SELECT, INSERT, UPDATE (no DELETE — preserve business history)
-- * detection_feedback: append-only SELECT, INSERT (no UPDATE, no DELETE)
DO $$
DECLARE
    app_role text := '${app_db_user}';
BEGIN
    IF app_role IS NOT NULL AND app_role <> '' AND app_role <> current_user
       AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        EXECUTE format(
            'GRANT SELECT, INSERT, UPDATE ON premium_requests, subscriptions TO %I',
            app_role);
        EXECUTE format(
            'GRANT SELECT, INSERT ON detection_feedback TO %I',
            app_role);
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
        GRANT SELECT, INSERT, UPDATE ON premium_requests, subscriptions TO anti_userbot_app;
        GRANT SELECT, INSERT ON detection_feedback TO anti_userbot_app;
    END IF;
END
$$;
