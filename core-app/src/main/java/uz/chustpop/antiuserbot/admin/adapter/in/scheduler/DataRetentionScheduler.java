package uz.chustpop.antiuserbot.admin.adapter.in.scheduler;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.usecase.MonitoredChatOnboardingService;
import uz.chustpop.antiuserbot.admin.application.usecase.PremiumSubscriptionService;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

/**
 * Nightly retention purge.
 *
 * <p>Children are always deleted through their parent's timestamp first (FK-safe): a fingerprint or
 * leak match created later than its group/external message would otherwise block the parent delete
 * and fail the whole purge every night. Evidence is append-only and can only be removed through the
 * {@code purge_expired_evidence} SECURITY DEFINER function (V6).
 */
@Component
public class DataRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionScheduler.class);

    private final JdbcTemplate jdbcTemplate;
    private final AntiUserbotProperties properties;
    private final MeterRegistry meterRegistry;
    private final MonitoredChatOnboardingService onboardingService;
    private final PremiumSubscriptionService premiumSubscriptionService;
    private final Clock clock;

    public DataRetentionScheduler(
            JdbcTemplate jdbcTemplate,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry,
            MonitoredChatOnboardingService onboardingService,
            PremiumSubscriptionService premiumSubscriptionService,
            Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.onboardingService = onboardingService;
        this.premiumSubscriptionService = premiumSubscriptionService;
        this.clock = clock;
    }

    @Scheduled(cron = "${anti-userbot.retention.cron:0 30 3 * * *}", zone = "UTC")
    @Transactional
    public Map<String, Integer> purgeExpiredTransientData() {
        Boolean acquired =
                jdbcTemplate.queryForObject(
                        "SELECT pg_try_advisory_xact_lock(hashtext('anti_userbot_retention_purge'))",
                        Boolean.class);
        if (!Boolean.TRUE.equals(acquired)) {
            return Map.of();
        }
        Instant now = clock.instant();
        AntiUserbotProperties.DetectionProperties detection = properties.detection();
        AntiUserbotProperties.OperationsProperties ops = properties.ops();
        Timestamp messageCutoff = cutoff(now, detection.retentionMessagesDays());
        Timestamp evidenceCutoff = cutoff(now, detection.retentionEvidenceDays());
        Timestamp updatesCutoff = cutoff(now, ops.retentionProcessedUpdatesDays());
        Timestamp outboxCutoff = cutoff(now, ops.retentionOutboxDays());
        Timestamp idempotencyCutoff = cutoff(now, 7);
        Timestamp loginCodeCutoff = cutoff(now, 1);

        Map<String, Integer> deleted = new LinkedHashMap<>();
        deleted.put(
                "leak_matches",
                jdbcTemplate.update(
                                "DELETE FROM leak_matches lm USING group_messages gm"
                                        + " WHERE lm.group_message_id = gm.id AND gm.sent_at < ?",
                                messageCutoff)
                        + jdbcTemplate.update(
                                "DELETE FROM leak_matches lm USING external_messages em"
                                        + " WHERE lm.external_message_id = em.id"
                                        + " AND em.published_at < ?",
                                messageCutoff)
                        + jdbcTemplate.update(
                                "DELETE FROM leak_matches WHERE created_at < ?", messageCutoff));
        deleted.put(
                "ad_fingerprints",
                jdbcTemplate.update(
                                "DELETE FROM ad_fingerprints af USING group_messages gm"
                                        + " WHERE af.group_message_id = gm.id AND gm.sent_at < ?",
                                messageCutoff)
                        + jdbcTemplate.update(
                                "DELETE FROM ad_fingerprints WHERE created_at < ?", messageCutoff));
        deleted.put(
                "group_messages",
                jdbcTemplate.update(
                        "DELETE FROM group_messages gm WHERE gm.sent_at < ?"
                                + " AND NOT EXISTS (SELECT 1 FROM ad_fingerprints af"
                                + " WHERE af.group_message_id = gm.id)"
                                + " AND NOT EXISTS (SELECT 1 FROM leak_matches lm"
                                + " WHERE lm.group_message_id = gm.id)",
                        messageCutoff));
        deleted.put(
                "external_messages",
                jdbcTemplate.update(
                        "DELETE FROM external_messages em WHERE em.published_at < ?"
                                + " AND NOT EXISTS (SELECT 1 FROM leak_matches lm"
                                + " WHERE lm.external_message_id = em.id)",
                        messageCutoff));
        deleted.put(
                "risk_assessments",
                jdbcTemplate.update(
                        "DELETE FROM risk_assessments WHERE is_current = false"
                                + " AND assessed_at < ?",
                        messageCutoff));
        deleted.put(
                "processed_updates",
                jdbcTemplate.update(
                        "DELETE FROM processed_updates WHERE received_at < ?", updatesCutoff));
        deleted.put(
                "outbox_tasks",
                jdbcTemplate.update(
                        "DELETE FROM outbox_tasks WHERE status IN ('COMPLETED', 'FAILED')"
                                + " AND updated_at < ?",
                        outboxCutoff));
        deleted.put(
                "api_idempotency_keys",
                jdbcTemplate.update(
                        "DELETE FROM api_idempotency_keys WHERE created_at < ?",
                        idempotencyCutoff));
        deleted.put(
                "admin_login_codes",
                jdbcTemplate.update(
                        "DELETE FROM admin_login_codes WHERE expires_at < ?", loginCodeCutoff));
        deleted.put(
                "revoked_jwt_tokens",
                jdbcTemplate.update(
                        "DELETE FROM revoked_jwt_tokens WHERE expires_at < ?",
                        Timestamp.from(now)));
        // Old usernames are personal data too: closed history intervals go with the evidence.
        deleted.put(
                "member_username_history",
                jdbcTemplate.update(
                        "DELETE FROM member_username_history"
                                + " WHERE seen_until IS NOT NULL AND seen_until < ?",
                        evidenceCutoff));
        // Alert rows stay (moderation history references them); their rendered text with names
        // and usernames is redacted once the evidence behind it has expired.
        deleted.put(
                "admin_alerts_redacted",
                jdbcTemplate.update(
                        "UPDATE admin_alerts SET rendered_text = '[retention: matn o''chirildi]',"
                                + " updated_at = ?, version = version + 1"
                                + " WHERE created_at < ? AND rendered_text NOT LIKE '[retention:%'",
                        Timestamp.from(now), evidenceCutoff));
        // Profiles of members not seen for the evidence retention period lose their free-text
        // personal data, unless an active ban or whitelist entry still needs the identity.
        deleted.put(
                "members_minimized",
                jdbcTemplate.update(
                        "UPDATE members m SET first_name = NULL, last_name = NULL, bio = NULL,"
                                + " updated_at = ?, version = m.version + 1"
                                + " WHERE m.last_seen_at < ?"
                                + " AND (m.first_name IS NOT NULL OR m.last_name IS NOT NULL"
                                + " OR m.bio IS NOT NULL)"
                                + " AND NOT EXISTS (SELECT 1 FROM moderation_decisions d"
                                + " WHERE d.member_id = m.id AND d.is_active_ban = true)"
                                + " AND NOT EXISTS (SELECT 1 FROM whitelist w"
                                + " WHERE w.member_id = m.id AND w.active = true)",
                        Timestamp.from(now),
                        evidenceCutoff));
        Integer evidence =
                jdbcTemplate.queryForObject(
                        "SELECT purge_expired_evidence(?)", Integer.class, evidenceCutoff);
        deleted.put("evidence", evidence == null ? 0 : evidence);
        deleted.put(
                "stale_pending_chats",
                onboardingService.cleanupStalePendingApprovals(Duration.ofDays(7)));
        deleted.put(
                "expired_subscriptions", premiumSubscriptionService.expireOverdueSubscriptions());

        deleted.forEach(
                (table, count) ->
                        meterRegistry
                                .counter("retention_rows_deleted_total", "table", table)
                                .increment(count));
        log.info("Retention purge completed: {}", deleted);
        return deleted;
    }

    private static Timestamp cutoff(Instant now, int days) {
        return Timestamp.from(now.minus(Duration.ofDays(days)));
    }
}
