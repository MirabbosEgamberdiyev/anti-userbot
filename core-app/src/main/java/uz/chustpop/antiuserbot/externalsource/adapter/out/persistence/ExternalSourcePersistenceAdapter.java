package uz.chustpop.antiuserbot.externalsource.adapter.out.persistence;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalMessageRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.LeakMatchRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.WorkerHeartbeatRepository;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSource;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceNotFoundException;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceStatus;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceType;
import uz.chustpop.antiuserbot.shared.domain.OptimisticConcurrencyException;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Repository
public class ExternalSourcePersistenceAdapter
        implements ExternalSourceRepository,
                ExternalMessageRepository,
                LeakMatchRepository,
                WorkerHeartbeatRepository {

    private static final RowMapper<ExternalSource> SOURCE_MAPPER =
            (rs, rowNum) ->
                    new ExternalSource(
                            rs.getObject("id", UUID.class),
                            rs.getObject("monitored_chat_id", UUID.class),
                            rs.getLong("telegram_chat_id"),
                            rs.getString("username"),
                            rs.getString("title"),
                            ExternalSourceType.valueOf(rs.getString("source_type")),
                            ExternalSourceStatus.valueOf(rs.getString("status")),
                            rs.getString("invite_link"),
                            rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("updated_at").toInstant(),
                            rs.getLong("version"));

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public ExternalSourcePersistenceAdapter(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Override
    public List<ExternalSource> findAll() {
        return jdbcTemplate.query(
                "SELECT * FROM external_sources ORDER BY created_at DESC", SOURCE_MAPPER);
    }

    @Override
    public List<ExternalSource> findForChat(UUID monitoredChatId) {
        return jdbcTemplate.query(
                """
                SELECT * FROM external_sources
                WHERE monitored_chat_id = ?
                ORDER BY created_at DESC
                """,
                SOURCE_MAPPER,
                monitoredChatId);
    }

    @Override
    public List<ExternalSource> findByStatus(ExternalSourceStatus status) {
        return jdbcTemplate.query(
                "SELECT * FROM external_sources WHERE status = ? ORDER BY created_at DESC",
                SOURCE_MAPPER,
                status.name());
    }

    @Override
    public Optional<ExternalSource> findByTelegramChatId(long telegramChatId) {
        return jdbcTemplate
                .query(
                        "SELECT * FROM external_sources WHERE telegram_chat_id = ?",
                        SOURCE_MAPPER,
                        telegramChatId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ExternalSource> findById(UUID id) {
        return jdbcTemplate
                .query("SELECT * FROM external_sources WHERE id = ?", SOURCE_MAPPER, id)
                .stream()
                .findFirst();
    }

    @Override
    public ExternalSource upsert(
            UUID id,
            long telegramChatId,
            String username,
            String title,
            ExternalSourceType sourceType,
            String inviteLink,
            Instant now) {
        return upsertForChat(
                id, null, telegramChatId, username, title, sourceType, inviteLink, now);
    }

    @Override
    public ExternalSource upsertForChat(
            UUID id,
            UUID monitoredChatId,
            long telegramChatId,
            String username,
            String title,
            ExternalSourceType sourceType,
            String inviteLink,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        String conflictClause =
                monitoredChatId != null
                        ? "ON CONFLICT (monitored_chat_id, telegram_chat_id) WHERE monitored_chat_id IS NOT NULL DO UPDATE SET"
                        : "ON CONFLICT (telegram_chat_id) WHERE monitored_chat_id IS NULL DO UPDATE SET";
        jdbcTemplate.update(
                """
                INSERT INTO external_sources (
                    id, monitored_chat_id, telegram_chat_id, username, title, source_type,
                    status, invite_link, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, 0)
                """
                        + conflictClause
                        + """
                    username = COALESCE(EXCLUDED.username, external_sources.username),
                    title = EXCLUDED.title,
                    source_type = EXCLUDED.source_type,
                    status = 'ACTIVE',
                    invite_link = COALESCE(EXCLUDED.invite_link, external_sources.invite_link),
                    updated_at = EXCLUDED.updated_at,
                    version = external_sources.version + 1
                """,
                id,
                monitoredChatId,
                telegramChatId,
                username,
                title,
                sourceType.name(),
                inviteLink,
                ts,
                ts);
        List<ExternalSource> found =
                monitoredChatId != null
                        ? jdbcTemplate.query(
                                "SELECT * FROM external_sources WHERE monitored_chat_id = ? AND telegram_chat_id = ?",
                                SOURCE_MAPPER,
                                monitoredChatId,
                                telegramChatId)
                        : jdbcTemplate.query(
                                "SELECT * FROM external_sources WHERE monitored_chat_id IS NULL AND telegram_chat_id = ?",
                                SOURCE_MAPPER,
                                telegramChatId);
        return found.stream()
                .findFirst()
                .orElseThrow(
                        () -> new IllegalStateException("External source missing after upsert"));
    }

    @Override
    public ExternalSource updateStatus(
            UUID id, ExternalSourceStatus status, Optional<Long> expectedVersion, Instant now) {
        int updated;
        if (expectedVersion.isPresent()) {
            updated =
                    jdbcTemplate.update(
                            """
                    UPDATE external_sources
                    SET status = ?, updated_at = ?, version = version + 1
                    WHERE id = ? AND version = ?
                    """,
                            status.name(),
                            Timestamp.from(now),
                            id,
                            expectedVersion.get());
            if (updated == 0) {
                if (findById(id).isEmpty()) {
                    throw new ExternalSourceNotFoundException(id);
                }
                throw new OptimisticConcurrencyException(
                        "External source version mismatch for id=" + id);
            }
        } else {
            updated =
                    jdbcTemplate.update(
                            """
                    UPDATE external_sources
                    SET status = ?, updated_at = ?, version = version + 1
                    WHERE id = ?
                    """,
                            status.name(),
                            Timestamp.from(now),
                            id);
            if (updated == 0) {
                throw new ExternalSourceNotFoundException(id);
            }
        }
        return findById(id).orElseThrow(() -> new ExternalSourceNotFoundException(id));
    }

    @Override
    public Optional<UUID> insertIfAbsent(NewExternalMessage msg) {
        List<UUID> ids =
                jdbcTemplate.query(
                        """
                INSERT INTO external_messages (
                    id, external_source_id, source_chat_id, message_id,
                    external_author_id, external_author_username, message_link,
                    message_type, masked_text, route, phone_hmac, simhash,
                    published_at, created_at, normalized_text_hash,
                    forward_origin_user_id, forward_origin_chat_id, text_tokens
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (source_chat_id, message_id) DO NOTHING
                RETURNING id
                """,
                        ps -> {
                            ps.setObject(1, msg.id());
                            ps.setObject(2, msg.externalSourceId());
                            ps.setLong(3, msg.sourceChatId());
                            ps.setLong(4, msg.messageId());
                            if (msg.externalAuthorId() != null) {
                                ps.setLong(5, msg.externalAuthorId());
                            } else {
                                ps.setNull(5, Types.BIGINT);
                            }
                            ps.setString(6, msg.externalAuthorUsername());
                            ps.setString(7, msg.messageLink());
                            ps.setString(8, msg.messageType());
                            ps.setString(9, msg.maskedText());
                            ps.setString(10, msg.route());
                            ps.setBytes(11, msg.phoneHmac());
                            ps.setLong(12, msg.simhash());
                            ps.setTimestamp(13, Timestamp.from(msg.publishedAt()));
                            ps.setTimestamp(14, Timestamp.from(msg.createdAt()));
                            ps.setBytes(15, msg.normalizedTextHash());
                            setNullableLong(ps, 16, msg.forwardOriginUserId());
                            setNullableLong(ps, 17, msg.forwardOriginChatId());
                            ps.setInt(18, msg.textTokens());
                        },
                        (rs, rowNum) -> rs.getObject("id", UUID.class));
        return ids.stream().findFirst();
    }

    @Override
    public Optional<StoredContent> findContent(long sourceChatId, long messageId) {
        return jdbcTemplate
                .query(
                        """
                        SELECT COALESCE(content_since, published_at) AS content_since,
                               route, phone_hmac, simhash, normalized_text_hash
                        FROM external_messages
                        WHERE source_chat_id = ? AND message_id = ?
                        """,
                        (rs, rowNum) ->
                                new StoredContent(
                                        rs.getTimestamp("content_since").toInstant(),
                                        rs.getString("route"),
                                        rs.getBytes("phone_hmac"),
                                        rs.getLong("simhash"),
                                        rs.getBytes("normalized_text_hash")),
                        sourceChatId,
                        messageId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<UUID> updateEditedContent(NewExternalMessage msg, Instant contentSince) {
        jdbcTemplate.update(
                """
                INSERT INTO external_message_versions (
                    external_message_id, route, phone_hmac, simhash, normalized_text_hash,
                    text_tokens, content_since)
                SELECT id, route, phone_hmac, simhash, normalized_text_hash, text_tokens,
                       COALESCE(content_since, published_at)
                FROM external_messages
                WHERE source_chat_id = ? AND message_id = ?
                  AND message_type = 'PASSENGER_AVAILABLE'
                  AND (COALESCE(content_since, published_at) <> ?
                       OR ? <> 'PASSENGER_AVAILABLE')
                """,
                msg.sourceChatId(),
                msg.messageId(),
                Timestamp.from(contentSince),
                msg.messageType());
        List<UUID> ids =
                jdbcTemplate.query(
                        """
                UPDATE external_messages
                SET message_type = ?, masked_text = ?, route = ?, phone_hmac = ?, simhash = ?,
                    normalized_text_hash = ?, edited_at = ?, text_tokens = ?, content_since = ?
                WHERE source_chat_id = ? AND message_id = ?
                RETURNING id
                """,
                        ps -> {
                            ps.setString(1, msg.messageType());
                            ps.setString(2, msg.maskedText());
                            ps.setString(3, msg.route());
                            ps.setBytes(4, msg.phoneHmac());
                            ps.setLong(5, msg.simhash());
                            ps.setBytes(6, msg.normalizedTextHash());
                            ps.setTimestamp(7, Timestamp.from(msg.createdAt()));
                            ps.setInt(8, msg.textTokens());
                            ps.setTimestamp(9, Timestamp.from(contentSince));
                            ps.setLong(10, msg.sourceChatId());
                            ps.setLong(11, msg.messageId());
                        },
                        (rs, rowNum) -> rs.getObject("id", UUID.class));
        return ids.stream().findFirst();
    }

    @Override
    public List<StoredExternalMessage> findUnmatchedPassengerAds(
            Instant from, Instant to, int limit) {
        Timestamp start = Timestamp.from(from);
        Timestamp end = Timestamp.from(to);
        return jdbcTemplate.query(
                """
                SELECT e.id, e.external_source_id, e.source_chat_id, e.message_id,
                       e.external_author_id, e.external_author_username, e.message_link,
                       e.message_type, e.masked_text, e.route, e.phone_hmac, e.simhash,
                       e.normalized_text_hash, e.text_tokens, e.forward_origin_user_id,
                       e.forward_origin_chat_id,
                       COALESCE(e.content_since, e.published_at) AS text_since
                FROM external_messages e
                WHERE ((e.content_since IS NULL AND e.published_at BETWEEN ? AND ?)
                       OR e.content_since BETWEEN ? AND ?)
                  AND e.message_type = 'PASSENGER_AVAILABLE'
                  -- Looked up per ad: as NOT EXISTS the planner may read all matches instead.
                  AND (SELECT lm.id FROM leak_matches lm
                       WHERE lm.external_message_id = e.id LIMIT 1) IS NULL
                UNION ALL
                SELECT e.id, e.external_source_id, e.source_chat_id, e.message_id,
                       e.external_author_id, e.external_author_username, e.message_link,
                       'PASSENGER_AVAILABLE', e.masked_text, v.route, v.phone_hmac, v.simhash,
                       v.normalized_text_hash, v.text_tokens, e.forward_origin_user_id,
                       e.forward_origin_chat_id, v.content_since
                FROM external_message_versions v
                JOIN external_messages e ON e.id = v.external_message_id
                WHERE v.content_since BETWEEN ? AND ?
                  AND (SELECT lm.id FROM leak_matches lm
                       WHERE lm.external_message_id = e.id LIMIT 1) IS NULL
                ORDER BY text_since
                LIMIT ?
                """,
                ExternalSourcePersistenceAdapter::mapStoredMessage,
                start,
                end,
                start,
                end,
                start,
                end,
                limit);
    }

    @Override
    public List<OwnPost> findOwnPassengerAds(
            long externalAuthorId, UUID exceptId, Instant from, Instant to, int limit) {
        return jdbcTemplate.query(
                """
                SELECT p.route, p.phone_hmac, p.simhash, p.normalized_text_hash, p.text_since
                FROM external_messages e
                CROSS JOIN LATERAL (
                    SELECT e.route, e.phone_hmac, e.simhash, e.normalized_text_hash,
                           COALESCE(e.content_since, e.published_at) AS text_since
                    WHERE e.id <> ? AND e.message_type = 'PASSENGER_AVAILABLE'
                    UNION ALL
                    SELECT v.route, v.phone_hmac, v.simhash, v.normalized_text_hash,
                           v.content_since
                    FROM external_message_versions v
                    WHERE v.external_message_id = e.id) p
                WHERE e.external_author_id = ?
                  AND p.text_since BETWEEN ? AND ?
                  AND (e.forward_origin_user_id = e.external_author_id
                       OR (e.forward_origin_user_id IS NULL AND e.forward_origin_chat_id IS NULL))
                  AND NOT EXISTS (
                      SELECT 1 FROM leak_matches lm WHERE lm.external_message_id = e.id)
                ORDER BY p.text_since
                LIMIT ?
                """,
                (rs, rowNum) ->
                        new OwnPost(
                                rs.getString("route"),
                                rs.getBytes("phone_hmac"),
                                rs.getLong("simhash"),
                                rs.getBytes("normalized_text_hash"),
                                rs.getTimestamp("text_since").toInstant()),
                exceptId,
                externalAuthorId,
                Timestamp.from(from),
                Timestamp.from(to),
                limit);
    }

    private static StoredExternalMessage mapStoredMessage(java.sql.ResultSet rs, int rowNum)
            throws java.sql.SQLException {
        return new StoredExternalMessage(
                rs.getObject("id", UUID.class),
                rs.getObject("external_source_id", UUID.class),
                rs.getLong("source_chat_id"),
                rs.getLong("message_id"),
                rs.getObject("external_author_id", Long.class),
                rs.getString("external_author_username"),
                rs.getString("message_link"),
                rs.getString("message_type"),
                rs.getString("masked_text"),
                rs.getString("route"),
                rs.getBytes("phone_hmac"),
                rs.getLong("simhash"),
                rs.getBytes("normalized_text_hash"),
                rs.getInt("text_tokens"),
                rs.getObject("forward_origin_user_id", Long.class),
                rs.getObject("forward_origin_chat_id", Long.class),
                rs.getTimestamp("text_since").toInstant());
    }

    private static void setNullableLong(java.sql.PreparedStatement ps, int index, Long value)
            throws java.sql.SQLException {
        if (value != null) {
            ps.setLong(index, value);
        } else {
            ps.setNull(index, Types.BIGINT);
        }
    }

    @Override
    public List<UUID> findMatchedGroupMessages(UUID externalMessageId) {
        return jdbcTemplate.queryForList(
                "SELECT group_message_id FROM leak_matches WHERE external_message_id = ?",
                UUID.class,
                externalMessageId);
    }

    @Override
    public boolean insertIfAbsent(NewLeakMatch match) {
        int rows =
                jdbcTemplate.update(
                        """
                INSERT INTO leak_matches (
                    id, external_message_id, group_message_id, external_source_id,
                    original_member_id, original_telegram_user_id,
                    external_author_id, external_author_username, external_author_in_group,
                    similarity_score, phone_matched, route_matched, delay_seconds,
                    match_reason, created_at, exact_copy, forwarded_original
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (external_message_id, group_message_id) DO NOTHING
                """,
                        ps -> {
                            ps.setObject(1, match.id());
                            ps.setObject(2, match.externalMessageId());
                            ps.setObject(3, match.groupMessageId());
                            ps.setObject(4, match.externalSourceId());
                            ps.setObject(5, match.originalMemberId());
                            if (match.originalTelegramUserId() != null) {
                                ps.setLong(6, match.originalTelegramUserId());
                            } else {
                                ps.setNull(6, Types.BIGINT);
                            }
                            if (match.externalAuthorId() != null) {
                                ps.setLong(7, match.externalAuthorId());
                            } else {
                                ps.setNull(7, Types.BIGINT);
                            }
                            ps.setString(8, match.externalAuthorUsername());
                            ps.setBoolean(9, match.externalAuthorInGroup());
                            ps.setDouble(10, match.similarityScore());
                            ps.setBoolean(11, match.phoneMatched());
                            ps.setBoolean(12, match.routeMatched());
                            ps.setLong(13, match.delaySeconds());
                            ps.setString(14, match.matchReason());
                            ps.setTimestamp(15, Timestamp.from(match.createdAt()));
                            ps.setBoolean(16, match.exactCopy());
                            ps.setBoolean(17, match.forwardedOriginal());
                        });
        return rows > 0;
    }

    @Override
    public long countFastCopiesForSourceSince(
            UUID externalSourceId, long maxDelaySeconds, Instant since) {
        Long count =
                jdbcTemplate.queryForObject(
                        """
                SELECT count(*) FROM leak_matches
                WHERE external_source_id = ?
                  AND delay_seconds <= ?
                  AND created_at >= ?
                """,
                        Long.class,
                        externalSourceId,
                        maxDelaySeconds,
                        Timestamp.from(since));
        return count != null ? count : 0L;
    }

    @Override
    public HeartbeatTransition upsertHeartbeat(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail,
            Instant stuckSince,
            Instant now) {
        record PreviousHeartbeat(
                String status,
                String authState,
                boolean wasDownAlerted,
                String alertedStatus,
                Instant since) {}
        Optional<PreviousHeartbeat> prev =
                jdbcTemplate
                        .query(
                                """
                                SELECT status, auth_state,
                                       down_alert_sent_at IS NOT NULL AS down_alerted,
                                       alerted_status,
                                       COALESCE(status_changed_at, created_at) AS since
                                FROM worker_heartbeats WHERE worker_id = ?
                                """,
                                (rs, rowNum) ->
                                        new PreviousHeartbeat(
                                                rs.getString("status"),
                                                rs.getString("auth_state"),
                                                rs.getBoolean("down_alerted"),
                                                rs.getString("alerted_status"),
                                                rs.getTimestamp("since").toInstant()),
                                workerId)
                        .stream()
                        .findFirst();

        boolean healthy = "UP".equalsIgnoreCase(status);
        boolean stuck =
                !healthy
                        && prev.filter(p -> status.equalsIgnoreCase(p.status()))
                                .filter(p -> p.since().isBefore(stuckSince))
                                .isPresent();
        // Code, then password: each step waits for something else from the admin.
        boolean newLoginStep =
                "AUTH_REQUIRED".equalsIgnoreCase(status)
                        && authState != null
                        && prev.map(p -> !authState.equalsIgnoreCase(p.authState())).orElse(true);
        boolean shouldAlertUnhealthy =
                newLoginStep
                        || (stuck
                                        || "AUTH_REQUIRED".equalsIgnoreCase(status)
                                        || "DEGRADED".equalsIgnoreCase(status))
                                && prev.map(p -> !status.equalsIgnoreCase(p.alertedStatus()))
                                        .orElse(true);
        boolean recoveredToUp =
                healthy
                        && prev.map(
                                        p ->
                                                p.wasDownAlerted()
                                                        || (p.alertedStatus() != null
                                                                && !"UP"
                                                                        .equalsIgnoreCase(
                                                                                p.alertedStatus())))
                                .orElse(false);

        String nextAlertedStatus =
                healthy
                        ? "UP"
                        : (shouldAlertUnhealthy
                                ? status.toUpperCase()
                                : prev.map(PreviousHeartbeat::alertedStatus).orElse(null));
        boolean statusChanged = prev.map(p -> !status.equalsIgnoreCase(p.status())).orElse(true);

        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                INSERT INTO worker_heartbeats (
                    id, worker_id, last_heartbeat_at, active_sources_count,
                    status, auth_state, status_detail, status_changed_at, alerted_status,
                    down_alert_sent_at, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, 0)
                ON CONFLICT (worker_id) DO UPDATE SET
                    last_heartbeat_at = EXCLUDED.last_heartbeat_at,
                    active_sources_count = EXCLUDED.active_sources_count,
                    status = EXCLUDED.status,
                    auth_state = EXCLUDED.auth_state,
                    status_detail = EXCLUDED.status_detail,
                    status_changed_at = CASE
                        WHEN ? THEN EXCLUDED.status_changed_at
                        ELSE worker_heartbeats.status_changed_at
                    END,
                    alerted_status = EXCLUDED.alerted_status,
                    down_alert_sent_at = NULL,
                    updated_at = EXCLUDED.updated_at,
                    version = worker_heartbeats.version + 1
                """,
                UuidV7.generate(clock),
                workerId,
                ts,
                activeSourcesCount,
                status,
                authState,
                detail,
                ts,
                nextAlertedStatus,
                ts,
                ts,
                statusChanged);
        return new HeartbeatTransition(recoveredToUp, shouldAlertUnhealthy);
    }

    @Override
    public List<String> markUnopenedSources(List<Long> chatIds, Instant now) {
        Long[] unopened = chatIds.toArray(Long[]::new);
        jdbcTemplate.update(
                """
                UPDATE external_sources SET unopened_notified_at = NULL
                WHERE unopened_notified_at IS NOT NULL AND telegram_chat_id <> ALL (?)
                """,
                (Object) unopened);
        return jdbcTemplate.queryForList(
                """
                UPDATE external_sources SET unopened_notified_at = ?
                WHERE telegram_chat_id = ANY (?)
                  AND status = 'ACTIVE'
                  AND unopened_notified_at IS NULL
                RETURNING title || COALESCE(' (@' || username || ')', '')
                """,
                String.class,
                Timestamp.from(now),
                unopened);
    }

    @Override
    public Optional<WorkerStatusView> findLatest() {
        return jdbcTemplate
                .query(
                        """
                        SELECT worker_id, status, auth_state, status_detail,
                               last_heartbeat_at, active_sources_count
                        FROM worker_heartbeats
                        ORDER BY last_heartbeat_at DESC
                        LIMIT 1
                        """,
                        (rs, rowNum) ->
                                new WorkerStatusView(
                                        rs.getString("worker_id"),
                                        rs.getString("status"),
                                        rs.getString("auth_state"),
                                        rs.getString("status_detail"),
                                        rs.getTimestamp("last_heartbeat_at").toInstant(),
                                        rs.getInt("active_sources_count")))
                .stream()
                .findFirst();
    }

    @Override
    public boolean tryAcquireStaleCheckLock() {
        Boolean acquired =
                jdbcTemplate.queryForObject(
                        "SELECT pg_try_advisory_xact_lock(hashtext('anti_userbot_worker_stale_check'))",
                        Boolean.class);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public List<String> markStaleWorkersDownAndReturnNewlyDown(
            Instant staleThreshold, Instant now) {
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.queryForList(
                """
                UPDATE worker_heartbeats
                SET status = 'DOWN',
                    alerted_status = 'DOWN',
                    status_changed_at = ?,
                    down_alert_sent_at = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE last_heartbeat_at < ?
                  AND down_alert_sent_at IS NULL
                RETURNING worker_id
                """,
                String.class,
                ts,
                ts,
                ts,
                Timestamp.from(staleThreshold));
    }

    @Override
    public boolean hasHealthyWorkerSince(Instant staleThreshold) {
        Long count =
                jdbcTemplate.queryForObject(
                        """
                SELECT count(*) FROM worker_heartbeats
                WHERE status = 'UP' AND last_heartbeat_at >= ?
                """,
                        Long.class,
                        Timestamp.from(staleThreshold));
        return count != null && count > 0;
    }
}
