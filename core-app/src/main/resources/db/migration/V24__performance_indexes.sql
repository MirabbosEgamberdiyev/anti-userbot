-- V24: Targeted composite and partial covering indexes based on live PostgreSQL EXPLAIN ANALYZE.
-- Non-destructive, zero-data-loss migration preserving all V1-V23 tables and data.
-- Rollback strategy: DROP INDEX IF EXISTS ix_ad_fingerprints_pending_check, ix_members_chat_seen_id,
--   ix_members_chat_stats, ix_risk_assessments_chat_elevated, ix_whitelist_chat_active,
--   ix_admin_alerts_created_risk, ix_admin_alerts_chat_created_risk,
--   ix_moderation_decisions_decided_type, ix_moderation_decisions_chat_decided_type,
--   ix_evidence_member_occurred;

-- Eliminates sequential scans every 15s by LateGroupAdScheduler (observed 2,979 seq_scans in prod).
CREATE INDEX IF NOT EXISTS ix_ad_fingerprints_pending_check
    ON ad_fingerprints (created_at)
    WHERE external_check_pending = true;

-- Eliminates Incremental Sort in MonitoringPersistenceAdapter.listChatMembers keyset pagination.
CREATE INDEX IF NOT EXISTS ix_members_chat_seen_id
    ON members (monitored_chat_id, last_seen_at DESC, id DESC)
    WHERE monitored_chat_id IS NOT NULL;

-- Covering index for fast computeChatMemberStats aggregation per tenant chat.
CREATE INDEX IF NOT EXISTS ix_members_chat_stats
    ON members (monitored_chat_id, membership_status, joined_at)
    WHERE monitored_chat_id IS NOT NULL;

-- Partial index scanning ONLY elevated current risk rows (typically <1% of table) instead of all LOW rows.
CREATE INDEX IF NOT EXISTS ix_risk_assessments_chat_elevated
    ON risk_assessments (monitored_chat_id, risk_level)
    WHERE is_current = true AND risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL');

-- Partial index for active whitelist count per chat.
CREATE INDEX IF NOT EXISTS ix_whitelist_chat_active
    ON whitelist (monitored_chat_id, member_id)
    WHERE active = true;

-- Fast KPI and daily trend aggregations for DetectionPersistenceAdapter & AnalyticsPersistenceAdapter.
CREATE INDEX IF NOT EXISTS ix_admin_alerts_created_risk
    ON admin_alerts (created_at DESC, risk_level);

CREATE INDEX IF NOT EXISTS ix_admin_alerts_chat_created_risk
    ON admin_alerts (monitored_chat_id, created_at DESC, risk_level)
    WHERE monitored_chat_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_moderation_decisions_decided_type
    ON moderation_decisions (decided_at DESC, decision_type);

CREATE INDEX IF NOT EXISTS ix_moderation_decisions_chat_decided_type
    ON moderation_decisions (monitored_chat_id, decided_at DESC, decision_type)
    WHERE monitored_chat_id IS NOT NULL;

-- Instant evidence timeline lookup when opening Member Detail Drawer.
CREATE INDEX IF NOT EXISTS ix_evidence_member_occurred
    ON evidence (member_id, occurred_at DESC);
