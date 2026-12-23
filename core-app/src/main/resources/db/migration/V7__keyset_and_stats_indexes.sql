-- Keyset pagination of GET /api/v1/suspicious-members: ORDER BY assessed_at DESC, member_id DESC
-- over the current assessment of every member, with or without a risk level filter. The old
-- (risk_level, assessed_at) index is a prefix of the new level index and is replaced by it.
CREATE INDEX ix_risk_assessments_current_keyset
    ON risk_assessments (assessed_at DESC, member_id DESC)
    WHERE is_current = true;

CREATE INDEX ix_risk_assessments_level_current_keyset
    ON risk_assessments (risk_level, assessed_at DESC, member_id DESC)
    WHERE is_current = true;

DROP INDEX IF EXISTS ix_risk_assessments_level_current;

-- /stats and the daily digest count alerts and decisions per time range.
CREATE INDEX ix_admin_alerts_created_at ON admin_alerts (created_at);
CREATE INDEX ix_moderation_decisions_decided_at ON moderation_decisions (decided_at);
