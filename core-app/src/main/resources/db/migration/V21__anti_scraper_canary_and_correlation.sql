-- V21: Anti-scraper defense tables for canary traps (honeypots),
-- leak-window suspect correlations, and configurable competitor bot/VIP watchlist patterns.

CREATE TABLE canary_traps (
    id                         uuid        PRIMARY KEY,
    monitored_chat_id          uuid        NOT NULL REFERENCES monitored_chats (id),
    canary_code                text        NOT NULL,
    message_text               text        NOT NULL,
    canary_phone_encrypted     bytea,
    canary_phone_hmac          bytea,
    posted_telegram_message_id bigint,
    posted_at                  timestamptz,
    created_by_telegram_id     bigint      NOT NULL,
    status                     text        NOT NULL CHECK (status IN ('ACTIVE', 'TRIGGERED', 'EXPIRED')),
    triggered_at               timestamptz,
    leak_delay_seconds         bigint,
    reported_source_label      text,
    notes                      text,
    created_at                 timestamptz NOT NULL DEFAULT now(),
    updated_at                 timestamptz NOT NULL DEFAULT now(),
    version                    bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_canary_traps_code ON canary_traps (canary_code);
CREATE INDEX ix_canary_traps_chat_status ON canary_traps (monitored_chat_id, status, created_at DESC);
CREATE INDEX ix_canary_traps_phone_hmac ON canary_traps (canary_phone_hmac) WHERE canary_phone_hmac IS NOT NULL;

CREATE TABLE leak_suspect_correlations (
    id                 uuid        PRIMARY KEY,
    monitored_chat_id  uuid        NOT NULL REFERENCES monitored_chats (id),
    leak_event_ref     text        NOT NULL,
    member_id          uuid        NOT NULL REFERENCES members (id),
    telegram_user_id   bigint      NOT NULL,
    correlation_type   text        NOT NULL CHECK (correlation_type IN (
        'JOINED_BEFORE_LEAK', 'PRESENT_IN_MULTIPLE_LEAKS', 'PROFILE_MATCH', 'BOT_PROMO'
    )),
    score_contribution integer     NOT NULL DEFAULT 0,
    observed_at        timestamptz NOT NULL,
    evidence_note      text        NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX ux_leak_suspect_corr_chat_ref_member
    ON leak_suspect_correlations (monitored_chat_id, leak_event_ref, member_id);
CREATE INDEX ix_leak_suspect_corr_chat_member
    ON leak_suspect_correlations (monitored_chat_id, member_id, observed_at DESC);
CREATE INDEX ix_leak_suspect_corr_chat_observed
    ON leak_suspect_correlations (monitored_chat_id, observed_at DESC);

CREATE TABLE scraper_watchlist_patterns (
    id                     uuid        PRIMARY KEY,
    monitored_chat_id      uuid        REFERENCES monitored_chats (id),
    pattern_type           text        NOT NULL CHECK (pattern_type IN (
        'BOT_USERNAME', 'ADMIN_USERNAME', 'TEXT_PHRASE', 'INVITE_LINK'
    )),
    pattern_value          text        NOT NULL,
    label                  text        NOT NULL,
    severity               text        NOT NULL CHECK (severity IN ('HIGH', 'MEDIUM')),
    active                 boolean     NOT NULL DEFAULT true,
    created_by_telegram_id bigint,
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now(),
    version                bigint      NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX ux_scraper_watchlist_global_unique
    ON scraper_watchlist_patterns (pattern_type, lower(pattern_value))
    WHERE monitored_chat_id IS NULL;
CREATE UNIQUE INDEX ux_scraper_watchlist_chat_unique
    ON scraper_watchlist_patterns (monitored_chat_id, pattern_type, lower(pattern_value))
    WHERE monitored_chat_id IS NOT NULL;
CREATE INDEX ix_scraper_watchlist_active
    ON scraper_watchlist_patterns (active, monitored_chat_id);

-- Global seed rules targeting observed taxi ad-scraper bots and VIP relay templates.
INSERT INTO scraper_watchlist_patterns (
    id, monitored_chat_id, pattern_type, pattern_value, label, severity, active
) VALUES
    ('01950000-0000-7000-8000-000000000101', NULL, 'BOT_USERNAME', 'tezkor_taxibot', 'Tezda yuramiz (e''lon o''g''irlovchi bot)', 'HIGH', true),
    ('01950000-0000-7000-8000-000000000102', NULL, 'BOT_USERNAME', 'grouphelptaxsibot', 'TEZ TOP (VIP zakaz boti)', 'HIGH', true),
    ('01950000-0000-7000-8000-000000000103', NULL, 'ADMIN_USERNAME', 'tezkor_taksi_admin', 'Tezda yuramiz admin akkaunti', 'HIGH', true),
    ('01950000-0000-7000-8000-000000000104', NULL, 'ADMIN_USERNAME', 'pravaolamiz_admin', 'TEZ TOP admin akkaunti', 'HIGH', true),
    ('01950000-0000-7000-8000-000000000105', NULL, 'TEXT_PHRASE', 'yangi taxi so''rovi', 'Avtomatik zakaz kartochkasi sarlavhasi', 'MEDIUM', true),
    ('01950000-0000-7000-8000-000000000106', NULL, 'TEXT_PHRASE', 'asl xabarga o''tish', 'Ko''chirilgan e''lon havola matni', 'MEDIUM', true),
    ('01950000-0000-7000-8000-000000000107', NULL, 'TEXT_PHRASE', 'bepul zakaz ochish', 'Pullik VIP zakaz boti reklamasi', 'MEDIUM', true),
    ('01950000-0000-7000-8000-000000000108', NULL, 'TEXT_PHRASE', 'vip guruh', 'Yopiq pullik guruh reklamasi', 'MEDIUM', true),
    ('01950000-0000-7000-8000-000000000109', NULL, 'TEXT_PHRASE', 'avtomatik jo''natadi', 'E''lon ko''chiruvchi bot tavsifi', 'MEDIUM', true)
ON CONFLICT DO NOTHING;

-- Least-privilege runtime grants.
DO $$
DECLARE
    app_role text := '${app_db_user}';
BEGIN
    IF app_role IS NOT NULL AND app_role <> '' AND app_role <> current_user
       AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        EXECUTE format(
            'GRANT SELECT, INSERT, UPDATE, DELETE ON canary_traps, leak_suspect_correlations, scraper_watchlist_patterns TO %I',
            app_role);
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON canary_traps, leak_suspect_correlations, scraper_watchlist_patterns TO anti_userbot_app;
    END IF;
END
$$;
