-- Enforces least-privilege runtime permissions when the restricted app role exists.
-- Append-only tables (evidence, admin_audit_log) allow INSERT and SELECT only.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
        GRANT USAGE ON SCHEMA public TO anti_userbot_app;

        GRANT SELECT, INSERT, UPDATE, DELETE ON
            processed_updates,
            members,
            member_username_history,
            group_messages,
            ad_fingerprints,
            external_sources,
            external_messages,
            leak_matches,
            risk_assessments,
            admin_alerts,
            moderation_decisions,
            whitelist,
            settings,
            worker_heartbeats,
            outbox_tasks,
            api_idempotency_keys
        TO anti_userbot_app;

        REVOKE ALL ON evidence, admin_audit_log FROM anti_userbot_app;
        GRANT SELECT, INSERT ON evidence, admin_audit_log TO anti_userbot_app;
    END IF;
END
$$;
