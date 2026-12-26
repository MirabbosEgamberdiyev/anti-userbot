package uz.chustpop.antiuserbot.alerting.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.SourceLeakNoticeRepository;

@Repository
public class AlertingPersistenceAdapter
        implements AdminAlertRepository, OutboxTaskRepository, SourceLeakNoticeRepository {

    private static final RowMapper<StoredAlert> ALERT_MAPPER =
            (rs, rowNum) -> {
                Timestamp watchTs = rs.getTimestamp("watch_until");
                return new StoredAlert(
                        rs.getObject("id", UUID.class),
                        rs.getObject("member_id", UUID.class),
                        rs.getLong("alert_window"),
                        rs.getTimestamp("window_expires_at").toInstant(),
                        rs.getString("risk_level"),
                        rs.getInt("risk_score"),
                        rs.getLong("admin_chat_id"),
                        rs.getObject("telegram_message_id", Long.class),
                        rs.getString("delivery_status"),
                        rs.getString("resolution_status"),
                        watchTs != null ? watchTs.toInstant() : null,
                        rs.getString("rendered_text"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant());
            };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public AlertingPersistenceAdapter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<StoredAlert> findActiveWindowAlert(UUID memberId, Instant now) {
        return jdbcTemplate
                .query(
                        """
                        SELECT * FROM admin_alerts
                        WHERE member_id = ? AND window_expires_at > ?
                        ORDER BY created_at DESC
                        LIMIT 1
                        """,
                        ALERT_MAPPER,
                        memberId,
                        Timestamp.from(now))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<StoredAlert> findLatestWatchAlert(UUID memberId, Instant now) {
        return jdbcTemplate
                .query(
                        """
                        SELECT * FROM admin_alerts
                        WHERE member_id = ?
                          AND resolution_status = 'WATCHING'
                          AND watch_until > ?
                        ORDER BY updated_at DESC
                        LIMIT 1
                        """,
                        ALERT_MAPPER,
                        memberId,
                        Timestamp.from(now))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<StoredAlert> findLatestAlert(UUID memberId) {
        return jdbcTemplate
                .query(
                        """
                        SELECT * FROM admin_alerts
                        WHERE member_id = ?
                        ORDER BY created_at DESC
                        LIMIT 1
                        """,
                        ALERT_MAPPER,
                        memberId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<StoredAlert> findById(UUID alertId) {
        return jdbcTemplate
                .query("SELECT * FROM admin_alerts WHERE id = ?", ALERT_MAPPER, alertId)
                .stream()
                .findFirst();
    }

    @Override
    public long countPriorAlertsForMember(UUID memberId, UUID excludeAlertId) {
        Long count =
                jdbcTemplate.queryForObject(
                        """
                SELECT count(*) FROM admin_alerts
                WHERE member_id = ? AND (CAST(? AS text) IS NULL OR id <> ?::uuid)
                """,
                        Long.class,
                        memberId,
                        excludeAlertId != null ? excludeAlertId.toString() : null,
                        excludeAlertId != null ? excludeAlertId.toString() : null);
        return count != null ? count : 0L;
    }

    @Override
    public StoredAlert insertAlert(NewAdminAlert alert) {
        Timestamp nowTs = Timestamp.from(alert.now());
        jdbcTemplate.update(
                """
                INSERT INTO admin_alerts (
                    id, member_id, alert_window, window_expires_at,
                    risk_level, risk_score, admin_chat_id, telegram_message_id,
                    delivery_status, resolution_status, watch_until,
                    rendered_text, retry_count, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, NULL, 'PENDING', 'OPEN', NULL, ?, 0, ?, ?, 0)
                ON CONFLICT (member_id, alert_window) DO NOTHING
                """,
                alert.id(),
                alert.memberId(),
                alert.alertWindow(),
                Timestamp.from(alert.windowExpiresAt()),
                alert.riskLevel(),
                alert.riskScore(),
                alert.adminChatId(),
                alert.renderedText(),
                nowTs,
                nowTs);
        // On a (same-second) window collision the already stored alert is returned; the caller
        // then updates it instead of creating a duplicate.
        return findById(alert.id())
                .or(() -> findByMemberWindow(alert.memberId(), alert.alertWindow()))
                .orElseThrow(() -> new IllegalStateException("Admin alert missing after insert"));
    }

    private Optional<StoredAlert> findByMemberWindow(UUID memberId, long alertWindow) {
        return jdbcTemplate
                .query(
                        "SELECT * FROM admin_alerts WHERE member_id = ? AND alert_window = ?",
                        ALERT_MAPPER,
                        memberId,
                        alertWindow)
                .stream()
                .findFirst();
    }

    @Override
    public void lockMemberAlerts(UUID memberId) {
        // Transaction-scoped advisory lock (same key space as detection) so concurrent risk
        // events for one member cannot both create a window alert.
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(7301, hashtext(?))", rs -> null, memberId.toString());
    }

    @Override
    public void updateAlertContent(
            UUID alertId, String riskLevel, int riskScore, String renderedText, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE admin_alerts
                SET risk_level = ?,
                    risk_score = ?,
                    rendered_text = ?,
                    resolution_status = 'OPEN',
                    watch_until = NULL,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                riskLevel,
                riskScore,
                renderedText,
                Timestamp.from(now),
                alertId);
    }

    @Override
    public void markSent(UUID alertId, long adminChatId, long telegramMessageId, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE admin_alerts
                SET admin_chat_id = ?,
                    telegram_message_id = ?,
                    delivery_status = 'SENT',
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                adminChatId,
                telegramMessageId,
                Timestamp.from(now),
                alertId);
    }

    @Override
    public void endWatches(UUID memberId, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                UPDATE admin_alerts
                SET watch_until = ?, updated_at = ?, version = version + 1
                WHERE member_id = ? AND resolution_status = 'WATCHING' AND watch_until > ?
                """,
                ts,
                ts,
                memberId,
                ts);
    }

    @Override
    public void closeAllWindows(Instant now) {
        Timestamp ts = Timestamp.from(now);
        // updated_at stays: it says since when the buttons may be used.
        jdbcTemplate.update(
                """
                UPDATE admin_alerts
                SET window_expires_at = LEAST(window_expires_at, ?),
                    watch_until = LEAST(watch_until, ?), version = version + 1
                WHERE window_expires_at > ? OR watch_until > ?
                """,
                ts,
                ts,
                ts,
                ts);
    }

    @Override
    public void markResolution(
            UUID alertId,
            String resolutionStatus,
            Instant watchUntil,
            String renderedText,
            Instant now) {
        jdbcTemplate.update(
                """
                UPDATE admin_alerts
                SET resolution_status = ?,
                    watch_until = ?,
                    rendered_text = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                resolutionStatus,
                watchUntil != null ? Timestamp.from(watchUntil) : null,
                renderedText,
                Timestamp.from(now),
                alertId);
    }

    @Override
    public boolean tryAcquireDigestLock() {
        Boolean acquired =
                jdbcTemplate.queryForObject(
                        "SELECT pg_try_advisory_xact_lock(hashtext('anti_userbot_daily_digest'))",
                        Boolean.class);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public List<DigestRow> findDigestCandidatesSince(Instant since) {
        return jdbcTemplate.query(
                """
                SELECT m.telegram_user_id, m.current_username, r.risk_level, r.risk_score, r.explanation
                FROM risk_assessments r
                JOIN members m ON m.id = r.member_id
                WHERE r.is_current = true
                  AND r.risk_level = 'MEDIUM'
                  AND r.assessed_at >= ?
                  -- The nightly reassessment lowers levels without anything new to report.
                  AND EXISTS (SELECT 1 FROM evidence e
                              WHERE e.member_id = r.member_id AND e.created_at >= ?)
                  -- NOT EXISTS, not LEFT JOIN ... IS NULL: the planner misjudges the latter on a small,
                  -- rarely analysed whitelist and then scans every member.
                  AND NOT EXISTS (SELECT 1 FROM whitelist w
                                  WHERE w.member_id = r.member_id AND w.active = true)
                  AND m.membership_status NOT IN ('ADMIN', 'CREATOR')
                ORDER BY r.risk_score DESC, r.assessed_at DESC
                LIMIT 50
                """,
                (rs, rowNum) ->
                        new DigestRow(
                                rs.getLong("telegram_user_id"),
                                rs.getString("current_username"),
                                rs.getString("risk_level"),
                                rs.getInt("risk_score"),
                                rs.getString("explanation")),
                Timestamp.from(since),
                Timestamp.from(since));
    }

    @Override
    public void enqueue(
            UUID id,
            String taskType,
            UUID aggregateId,
            Map<String, Object> payload,
            Instant availableAt) {
        Timestamp ts = Timestamp.from(availableAt);
        jdbcTemplate.update(
                """
                INSERT INTO outbox_tasks (
                    id, task_type, aggregate_id, payload, status, attempts,
                    available_at, last_error, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?::jsonb, 'PENDING', 0, ?, NULL, ?, ?, 0)
                """,
                id,
                taskType,
                aggregateId,
                toJson(payload),
                ts,
                ts,
                ts);
    }

    @Override
    public List<OutboxTask> claimPendingBatch(Instant now, Instant leaseExpiredBefore, int limit) {
        Timestamp nowTs = Timestamp.from(now);
        Timestamp leaseTs = Timestamp.from(leaseExpiredBefore);
        return jdbcTemplate.query(
                """
                WITH batch AS (
                    SELECT id FROM outbox_tasks
                    WHERE (status = 'PENDING' AND available_at <= ?)
                       OR (status = 'PROCESSING' AND updated_at < ?)
                    ORDER BY created_at
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_tasks o
                SET status = 'PROCESSING',
                    attempts = o.attempts + 1,
                    updated_at = ?
                FROM batch
                WHERE o.id = batch.id
                RETURNING o.id, o.task_type, o.aggregate_id, o.payload, o.attempts
                """,
                (rs, rowNum) ->
                        new OutboxTask(
                                rs.getObject("id", UUID.class),
                                rs.getString("task_type"),
                                rs.getObject("aggregate_id", UUID.class),
                                fromJson(rs.getString("payload")),
                                rs.getInt("attempts")),
                nowTs,
                leaseTs,
                limit,
                nowTs);
    }

    @Override
    public OutboxStats stats(Instant now) {
        // Explicit timestamptz parameters: an untyped "? - interval" is inferred as interval
        // arithmetic and the whole query fails ("timestamp with time zone > interval").
        Timestamp since = Timestamp.from(now.minus(java.time.Duration.ofHours(24)));
        return jdbcTemplate.queryForObject(
                """
                SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE status = 'PROCESSING') AS processing,
                       count(*) FILTER (WHERE status = 'FAILED'
                                        AND updated_at > CAST(? AS timestamptz)) AS failed,
                       coalesce(extract(epoch FROM (CAST(? AS timestamptz) - min(created_at)
                                FILTER (WHERE status = 'PENDING')))::bigint, 0) AS oldest
                FROM outbox_tasks
                WHERE status IN ('PENDING', 'PROCESSING')
                   OR (status = 'FAILED' AND updated_at > CAST(? AS timestamptz))
                """,
                (rs, rowNum) ->
                        new OutboxStats(
                                rs.getLong("pending"),
                                rs.getLong("processing"),
                                rs.getLong("failed"),
                                Math.max(0L, rs.getLong("oldest"))),
                since,
                Timestamp.from(now),
                since);
    }

    @Override
    public void markCompleted(UUID taskId, Instant now) {
        // Delivered notice texts (usernames, web login codes) are not kept in the database.
        jdbcTemplate.update(
                """
                UPDATE outbox_tasks
                SET status = 'COMPLETED',
                    payload = CASE WHEN task_type = 'SEND_NOTICE'
                        THEN jsonb_build_object('chatId', payload -> 'chatId', 'scrubbed', true)
                        ELSE payload END,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                Timestamp.from(now),
                taskId);
    }

    @Override
    public void deferWithoutAttempt(
            UUID taskId, Instant nextAvailableAt, String lastError, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE outbox_tasks
                SET status = 'PENDING',
                    attempts = greatest(attempts - 1, 0),
                    available_at = ?,
                    last_error = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                Timestamp.from(nextAvailableAt),
                lastError,
                Timestamp.from(now),
                taskId);
    }

    @Override
    public void recordSentParts(UUID taskId, int sentParts, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE outbox_tasks
                SET payload = payload || jsonb_build_object('sentParts', CAST(? AS integer)),
                    updated_at = ?
                WHERE id = ?
                """,
                sentParts,
                Timestamp.from(now),
                taskId);
    }

    @Override
    public void reschedule(UUID taskId, Instant nextAvailableAt, String lastError, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE outbox_tasks
                SET status = 'PENDING',
                    available_at = ?,
                    last_error = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                Timestamp.from(nextAvailableAt),
                lastError,
                Timestamp.from(now),
                taskId);
    }

    @Override
    public void markFailed(UUID taskId, String lastError, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE outbox_tasks
                SET status = 'FAILED',
                    payload = CASE WHEN task_type = 'SEND_NOTICE'
                        THEN jsonb_build_object('chatId', payload -> 'chatId', 'scrubbed', true)
                        ELSE payload END,
                    last_error = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                """,
                lastError,
                Timestamp.from(now),
                taskId);
    }

    @Override
    public boolean tryClaim(
            UUID externalSourceId, NoticeKind kind, Instant quietSince, Instant now) {
        int claimed =
                jdbcTemplate.update(
                        """
                        INSERT INTO source_leak_notices (external_source_id, notice_kind, notified_at)
                        VALUES (?, ?, ?)
                        ON CONFLICT (external_source_id, notice_kind) DO UPDATE
                        SET notified_at = EXCLUDED.notified_at
                        WHERE source_leak_notices.notified_at <= ?
                        """,
                        externalSourceId,
                        kind.name(),
                        Timestamp.from(now),
                        Timestamp.from(quietSince));
        return claimed > 0;
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize outbox payload", e);
        }
    }

    private Map<String, Object> fromJson(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to parse outbox payload", e);
        }
    }
}
