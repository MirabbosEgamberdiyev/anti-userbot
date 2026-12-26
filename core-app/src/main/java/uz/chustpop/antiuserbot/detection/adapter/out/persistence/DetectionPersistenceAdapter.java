package uz.chustpop.antiuserbot.detection.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.RiskSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberSummary;
import uz.chustpop.antiuserbot.detection.application.port.out.EvidenceRepository;
import uz.chustpop.antiuserbot.detection.application.port.out.RiskAssessmentRepository;
import uz.chustpop.antiuserbot.detection.domain.RiskLevel;
import uz.chustpop.antiuserbot.detection.domain.SignalCode;

@Repository
public class DetectionPersistenceAdapter implements EvidenceRepository, RiskAssessmentRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public DetectionPersistenceAdapter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean insertIfAbsent(NewEvidence ev) {
        String detailsJson = toJson(ev.details());
        int inserted =
                jdbcTemplate.update(
                        """
                INSERT INTO evidence (
                    id, monitored_chat_id, member_id, signal_code, occurred_at, external_link,
                    summary, details, dedup_key, created_at
                ) VALUES (
                    ?, (SELECT monitored_chat_id FROM members WHERE id = ?),
                    ?, ?, ?, ?, ?, ?::jsonb, ?, ?
                )
                ON CONFLICT (member_id, signal_code, dedup_key) DO NOTHING
                """,
                        ev.id(),
                        ev.memberId(),
                        ev.memberId(),
                        ev.signalCode().name(),
                        Timestamp.from(ev.occurredAt()),
                        ev.externalLink(),
                        ev.summary(),
                        detailsJson,
                        ev.dedupKey(),
                        Timestamp.from(ev.createdAt()));
        return inserted > 0;
    }

    @Override
    public List<StoredEvidence> findByMemberId(UUID memberId) {
        return jdbcTemplate.query(
                """
                SELECT id, signal_code, dedup_key, occurred_at, external_link, summary,
                       created_at
                FROM evidence
                WHERE member_id = ?
                ORDER BY occurred_at DESC
                """,
                (rs, rowNum) ->
                        new StoredEvidence(
                                rs.getObject("id", UUID.class),
                                SignalCode.valueOf(rs.getString("signal_code")),
                                rs.getString("dedup_key"),
                                rs.getTimestamp("occurred_at").toInstant(),
                                rs.getString("external_link"),
                                rs.getString("summary"),
                                rs.getTimestamp("created_at").toInstant()),
                memberId);
    }

    @Override
    public long countDistinctLeakSourcesForMember(
            UUID memberId, UUID currentSourceId, Instant since) {
        Long count =
                jdbcTemplate.queryForObject(
                        """
                SELECT count(DISTINCT source_id) FROM (
                    SELECT details->>'externalSourceId' AS source_id
                    FROM evidence
                    WHERE member_id = ? AND signal_code = 'A1' AND created_at > ?
                    UNION ALL
                    SELECT CAST(? AS text)
                ) s
                WHERE source_id IS NOT NULL
                """,
                        Long.class,
                        memberId,
                        Timestamp.from(since),
                        currentSourceId == null ? null : currentSourceId.toString());
        return count != null ? count : 0L;
    }

    @Override
    public Optional<RiskLevel> findCurrentLevel(UUID memberId) {
        return jdbcTemplate
                .query(
                        "SELECT risk_level FROM risk_assessments WHERE member_id = ? AND is_current = true",
                        (rs, rowNum) -> RiskLevel.valueOf(rs.getString("risk_level")),
                        memberId)
                .stream()
                .findFirst();
    }

    @Override
    public List<UUID> findElevatedMembers() {
        return jdbcTemplate.queryForList(
                """
                SELECT member_id FROM risk_assessments
                WHERE is_current = true AND risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL')
                ORDER BY member_id
                """,
                UUID.class);
    }

    @Override
    public void lockMember(UUID memberId) {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(7301, hashtext(?))", rs -> null, memberId.toString());
    }

    @Override
    public void recordCurrentAssessment(
            UUID assessmentId,
            UUID memberId,
            RiskLevel level,
            int score,
            String explanation,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                UPDATE risk_assessments
                SET is_current = false, updated_at = ?, version = version + 1
                WHERE member_id = ? AND is_current = true
                """,
                ts,
                memberId);
        jdbcTemplate.update(
                """
                INSERT INTO risk_assessments (
                    id, monitored_chat_id, member_id, risk_level, risk_score, explanation,
                    is_current, assessed_at, created_at, updated_at, version
                ) VALUES (
                    ?, (SELECT monitored_chat_id FROM members WHERE id = ?),
                    ?, ?, ?, ?, true, ?, ?, ?, 0
                )
                """,
                assessmentId,
                memberId,
                memberId,
                level.name(),
                score,
                explanation,
                ts,
                ts,
                ts);
    }

    @Override
    public SuspiciousMemberPage findSuspiciousMembers(
            String levelFilter, String cursor, int limit) {
        return findSuspiciousMembersForChat(null, levelFilter, cursor, limit);
    }

    @Override
    public SuspiciousMemberPage findSuspiciousMembersForChat(
            UUID monitoredChatId, String levelFilter, String cursor, int limit) {
        CursorKey cursorKey = decodeCursor(cursor);
        String normalizedLevel =
                (levelFilter == null || levelFilter.isBlank())
                        ? null
                        : levelFilter.toUpperCase(java.util.Locale.ROOT);
        StringBuilder sql =
                new StringBuilder(
                        """
                        SELECT m.id AS member_id, m.telegram_user_id, m.current_username,
                               m.first_name, m.membership_status, r.risk_level, r.risk_score,
                               r.explanation, r.assessed_at
                        FROM risk_assessments r
                        JOIN members m ON m.id = r.member_id
                        WHERE r.is_current = true
                        """);
        List<Object> args = new ArrayList<>();
        if (monitoredChatId != null) {
            sql.append(" AND m.monitored_chat_id = ?");
            args.add(monitoredChatId);
        }
        if (normalizedLevel != null) {
            sql.append(" AND r.risk_level = ?");
            args.add(normalizedLevel);
        }
        if (cursorKey != null) {
            sql.append(" AND (r.assessed_at, r.member_id) < (?, ?)");
            args.add(Timestamp.from(cursorKey.assessedAt()));
            args.add(cursorKey.memberId());
        }
        sql.append(" ORDER BY r.assessed_at DESC, r.member_id DESC LIMIT ?");
        args.add(limit + 1);

        List<SuspiciousMemberSummary> rows =
                jdbcTemplate.query(
                        sql.toString(),
                        (rs, rowNum) ->
                                new SuspiciousMemberSummary(
                                        rs.getObject("member_id", UUID.class),
                                        rs.getLong("telegram_user_id"),
                                        rs.getString("current_username"),
                                        rs.getString("first_name"),
                                        rs.getString("membership_status"),
                                        rs.getString("risk_level"),
                                        rs.getInt("risk_score"),
                                        rs.getString("explanation"),
                                        rs.getTimestamp("assessed_at").toInstant()),
                        args.toArray());

        String nextCursor = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            SuspiciousMemberSummary last = rows.getLast();
            nextCursor = encodeCursor(last.assessedAt(), last.memberId());
        }
        return new SuspiciousMemberPage(List.copyOf(rows), nextCursor);
    }

    @Override
    public List<RiskSnapshot> findHistory(UUID memberId) {
        return jdbcTemplate.query(
                """
                SELECT risk_level, risk_score, explanation, is_current, assessed_at
                FROM risk_assessments
                WHERE member_id = ?
                ORDER BY assessed_at DESC
                """,
                (rs, rowNum) ->
                        new RiskSnapshot(
                                rs.getString("risk_level"),
                                rs.getInt("risk_score"),
                                rs.getString("explanation"),
                                rs.getBoolean("is_current"),
                                rs.getTimestamp("assessed_at").toInstant()),
                memberId);
    }

    @Override
    public DetectionStats computeStats(Instant from, Instant to) {
        Timestamp fromTs = Timestamp.from(from);
        Timestamp toTs = Timestamp.from(to);

        Long alertsTotal =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_alerts WHERE created_at >= ? AND created_at <= ?",
                        Long.class,
                        fromTs,
                        toTs);
        Long highAlerts =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_alerts WHERE risk_level = 'HIGH' AND created_at >= ? AND created_at <= ?",
                        Long.class,
                        fromTs,
                        toTs);
        Long criticalAlerts =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_alerts WHERE risk_level = 'CRITICAL' AND created_at >= ? AND created_at <= ?",
                        Long.class,
                        fromTs,
                        toTs);
        Long bansCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM moderation_decisions WHERE decision_type = 'BAN' AND decided_at >= ? AND decided_at <= ?",
                        Long.class,
                        fromTs,
                        toTs);
        Long fpCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM moderation_decisions WHERE decision_type = 'FALSE_POSITIVE' AND decided_at >= ? AND decided_at <= ?",
                        Long.class,
                        fromTs,
                        toTs);

        long total = alertsTotal != null ? alertsTotal : 0L;
        long bans = bansCount != null ? bansCount : 0L;
        long fps = fpCount != null ? fpCount : 0L;
        long decided = bans + fps;
        double fpRate = decided > 0 ? (double) fps / decided : 0.0;

        return new DetectionStats(
                total,
                highAlerts != null ? highAlerts : 0L,
                criticalAlerts != null ? criticalAlerts : 0L,
                bans,
                fps,
                fpRate);
    }

    @Override
    public DetectionStats computeStatsForChat(UUID monitoredChatId, Instant from, Instant to) {
        if (monitoredChatId == null) {
            return computeStats(from, to);
        }
        Timestamp fromTs = Timestamp.from(from);
        Timestamp toTs = Timestamp.from(to);

        Long alertsTotal =
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*) FROM admin_alerts a
                        JOIN members m ON m.id = a.member_id
                        WHERE m.monitored_chat_id = ? AND a.created_at >= ? AND a.created_at <= ?
                        """,
                        Long.class,
                        monitoredChatId,
                        fromTs,
                        toTs);
        Long highAlerts =
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*) FROM admin_alerts a
                        JOIN members m ON m.id = a.member_id
                        WHERE m.monitored_chat_id = ? AND a.risk_level = 'HIGH'
                          AND a.created_at >= ? AND a.created_at <= ?
                        """,
                        Long.class,
                        monitoredChatId,
                        fromTs,
                        toTs);
        Long criticalAlerts =
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*) FROM admin_alerts a
                        JOIN members m ON m.id = a.member_id
                        WHERE m.monitored_chat_id = ? AND a.risk_level = 'CRITICAL'
                          AND a.created_at >= ? AND a.created_at <= ?
                        """,
                        Long.class,
                        monitoredChatId,
                        fromTs,
                        toTs);
        Long bansCount =
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*) FROM moderation_decisions d
                        JOIN members m ON m.id = d.member_id
                        WHERE m.monitored_chat_id = ? AND d.decision_type = 'BAN'
                          AND d.decided_at >= ? AND d.decided_at <= ?
                        """,
                        Long.class,
                        monitoredChatId,
                        fromTs,
                        toTs);
        Long fpCount =
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*) FROM moderation_decisions d
                        JOIN members m ON m.id = d.member_id
                        WHERE m.monitored_chat_id = ? AND d.decision_type = 'FALSE_POSITIVE'
                          AND d.decided_at >= ? AND d.decided_at <= ?
                        """,
                        Long.class,
                        monitoredChatId,
                        fromTs,
                        toTs);

        long total = alertsTotal != null ? alertsTotal : 0L;
        long bans = bansCount != null ? bansCount : 0L;
        long fps = fpCount != null ? fpCount : 0L;
        long decided = bans + fps;
        double fpRate = decided > 0 ? (double) fps / decided : 0.0;
        return new DetectionStats(
                total,
                highAlerts != null ? highAlerts : 0L,
                criticalAlerts != null ? criticalAlerts : 0L,
                bans,
                fps,
                fpRate);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize evidence details", e);
        }
    }

    private static String encodeCursor(Instant assessedAt, UUID memberId) {
        String raw = assessedAt.toEpochMilli() + ":" + memberId;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes());
    }

    private static CursorKey decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor));
            String[] parts = decoded.split(":", 2);
            return new CursorKey(
                    Instant.ofEpochMilli(Long.parseLong(parts[0])), UUID.fromString(parts[1]));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private record CursorKey(Instant assessedAt, UUID memberId) {}
}
