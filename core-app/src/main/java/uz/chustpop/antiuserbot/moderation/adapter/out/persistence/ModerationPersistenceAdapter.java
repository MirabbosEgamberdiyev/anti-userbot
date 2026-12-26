package uz.chustpop.antiuserbot.moderation.adapter.out.persistence;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort.AuditLogEntry;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort.ModerationDecisionView;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.WhitelistRepository;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;

@Repository
public class ModerationPersistenceAdapter
        implements ModerationDecisionRepository, WhitelistRepository, AdminAuditLogRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public ModerationPersistenceAdapter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean tryClaimBan(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant unbanAvailableUntil,
            Instant decidedAt,
            Instant pendingUntil) {
        Timestamp ts = Timestamp.from(decidedAt);
        int inserted =
                jdbcTemplate.update(
                        """
                INSERT INTO moderation_decisions (
                    id, monitored_chat_id, member_id, admin_alert_id, decision_type,
                    decided_by_telegram_id, decided_by_actor, reason,
                    is_active_ban, unban_available_until, decided_at,
                    created_at, updated_at, pending_until, version
                ) VALUES (
                    ?, (SELECT monitored_chat_id FROM members WHERE id = ?),
                    ?, ?, 'BAN', ?, ?, ?, true, ?, ?, ?, ?, ?, 0
                )
                ON CONFLICT (member_id) WHERE is_active_ban = true DO NOTHING
                """,
                        ps -> {
                            ps.setObject(1, id);
                            ps.setObject(2, memberId);
                            ps.setObject(3, memberId);
                            ps.setObject(4, adminAlertId);
                            if (decidedByTelegramId != null) {
                                ps.setLong(5, decidedByTelegramId);
                            } else {
                                ps.setNull(5, Types.BIGINT);
                            }
                            ps.setString(6, decidedByActor);
                            ps.setString(7, reason);
                            ps.setTimestamp(8, Timestamp.from(unbanAvailableUntil));
                            ps.setTimestamp(9, ts);
                            ps.setTimestamp(10, ts);
                            ps.setTimestamp(11, ts);
                            ps.setTimestamp(12, Timestamp.from(pendingUntil));
                        });
        return inserted > 0;
    }

    @Override
    public boolean confirmBan(UUID id, Instant decidedAt) {
        Timestamp ts = Timestamp.from(decidedAt);
        int confirmed =
                jdbcTemplate.update(
                        """
                        UPDATE moderation_decisions
                        SET pending_until = NULL, decided_at = ?, updated_at = ?,
                            version = version + 1
                        WHERE id = ? AND is_active_ban = true AND pending_until IS NOT NULL
                        """,
                        ts,
                        ts,
                        id);
        return confirmed > 0;
    }

    @Override
    public void releaseBanClaim(UUID id) {
        jdbcTemplate.update(
                "DELETE FROM moderation_decisions WHERE id = ? AND pending_until IS NOT NULL", id);
    }

    @Override
    public void endAllActiveBans(Instant now) {
        jdbcTemplate.update(
                "UPDATE moderation_decisions SET is_active_ban = false, updated_at = ?,"
                        + " version = version + 1 WHERE is_active_ban = true",
                Timestamp.from(now));
    }

    @Override
    public void abandonBanClaim(UUID id, Instant now) {
        jdbcTemplate.update(
                "UPDATE moderation_decisions SET pending_until = ?"
                        + " WHERE id = ? AND pending_until IS NOT NULL",
                Timestamp.from(now),
                id);
    }

    @Override
    public boolean tryClaimUnban(UUID banId, Instant now, Instant pendingUntil) {
        int claimed =
                jdbcTemplate.update(
                        """
                        UPDATE moderation_decisions
                        SET unban_pending_until = ?
                        WHERE id = ? AND is_active_ban = true
                          AND (unban_pending_until IS NULL OR unban_pending_until <= ?)
                        """,
                        Timestamp.from(pendingUntil),
                        banId,
                        Timestamp.from(now));
        return claimed > 0;
    }

    @Override
    public void releaseUnbanClaim(UUID banId) {
        jdbcTemplate.update(
                "UPDATE moderation_decisions SET unban_pending_until = NULL WHERE id = ?", banId);
    }

    @Override
    public Optional<ActiveBanRecord> findActiveBan(UUID memberId) {
        return jdbcTemplate
                .query(
                        """
                        SELECT id, unban_available_until, decided_at, pending_until,
                               unban_pending_until
                        FROM moderation_decisions
                        WHERE member_id = ? AND is_active_ban = true
                        """,
                        (rs, rowNum) -> {
                            Timestamp until = rs.getTimestamp("unban_available_until");
                            Timestamp pending = rs.getTimestamp("pending_until");
                            Timestamp unbanPending = rs.getTimestamp("unban_pending_until");
                            return new ActiveBanRecord(
                                    rs.getObject("id", UUID.class),
                                    until != null ? until.toInstant() : null,
                                    rs.getTimestamp("decided_at").toInstant(),
                                    pending != null ? pending.toInstant() : null,
                                    unbanPending != null ? unbanPending.toInstant() : null);
                        },
                        memberId)
                .stream()
                .findFirst();
    }

    @Override
    public boolean deactivateActiveBanAndRecordUnban(
            UUID unbanDecisionId,
            UUID memberId,
            UUID adminAlertId,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant decidedAt) {
        Timestamp ts = Timestamp.from(decidedAt);
        int lifted =
                jdbcTemplate.update(
                        """
                        UPDATE moderation_decisions
                        SET is_active_ban = false, pending_until = NULL,
                            unban_pending_until = NULL, updated_at = ?, version = version + 1
                        WHERE member_id = ? AND is_active_ban = true
                        """,
                        ts,
                        memberId);
        if (lifted == 0) {
            return false;
        }
        insertNonBanDecision(
                unbanDecisionId,
                memberId,
                adminAlertId,
                DecisionType.UNBAN,
                decidedByTelegramId,
                decidedByActor,
                reason,
                decidedAt);
        return true;
    }

    @Override
    public void insertNonBanDecision(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            DecisionType decisionType,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant decidedAt) {
        insertNonBanDecision(
                id,
                memberId,
                adminAlertId,
                decisionType,
                null,
                decidedByTelegramId,
                decidedByActor,
                reason,
                decidedAt);
    }

    @Override
    public void insertNonBanDecision(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            DecisionType decisionType,
            Integer durationHours,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant decidedAt) {
        Timestamp ts = Timestamp.from(decidedAt);
        jdbcTemplate.update(
                """
                INSERT INTO moderation_decisions (
                    id, monitored_chat_id, member_id, admin_alert_id, decision_type, duration_hours,
                    decided_by_telegram_id, decided_by_actor, reason,
                    is_active_ban, unban_available_until, decided_at,
                    created_at, updated_at, version
                ) VALUES (
                    ?, (SELECT monitored_chat_id FROM members WHERE id = ?),
                    ?, ?, ?, ?, ?, ?, ?, false, NULL, ?, ?, ?, 0
                )
                """,
                ps -> {
                    ps.setObject(1, id);
                    ps.setObject(2, memberId);
                    ps.setObject(3, memberId);
                    ps.setObject(4, adminAlertId);
                    ps.setString(5, decisionType.name());
                    if (durationHours != null) {
                        ps.setInt(6, durationHours);
                    } else {
                        ps.setNull(6, Types.INTEGER);
                    }
                    if (decidedByTelegramId != null) {
                        ps.setLong(7, decidedByTelegramId);
                    } else {
                        ps.setNull(7, Types.BIGINT);
                    }
                    ps.setString(8, decidedByActor);
                    ps.setString(9, reason);
                    ps.setTimestamp(10, ts);
                    ps.setTimestamp(11, ts);
                    ps.setTimestamp(12, ts);
                });
    }

    @Override
    public boolean isWhitelisted(UUID memberId) {
        Boolean exists =
                jdbcTemplate.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM whitelist WHERE member_id = ? AND active = true)",
                        Boolean.class,
                        memberId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Optional<Instant> findClearedAt(UUID memberId) {
        Timestamp clearedAt =
                jdbcTemplate.queryForObject(
                        """
                        SELECT greatest(
                            (SELECT updated_at FROM whitelist WHERE member_id = ? AND active = true),
                            (SELECT max(decided_at) FROM moderation_decisions
                             WHERE member_id = ? AND decision_type = 'FALSE_POSITIVE'))
                        """,
                        Timestamp.class,
                        memberId,
                        memberId);
        return Optional.ofNullable(clearedAt).map(Timestamp::toInstant);
    }

    @Override
    public void upsertWhitelist(
            UUID id, UUID memberId, String addedByActor, String reason, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                INSERT INTO whitelist (
                    id, monitored_chat_id, member_id, added_by_actor, reason, active,
                    created_at, updated_at, version
                ) VALUES (
                    ?, (SELECT monitored_chat_id FROM members WHERE id = ?),
                    ?, ?, ?, true, ?, ?, 0
                )
                ON CONFLICT (member_id) DO UPDATE SET
                    added_by_actor = EXCLUDED.added_by_actor,
                    reason = EXCLUDED.reason,
                    active = true,
                    updated_at = EXCLUDED.updated_at,
                    version = whitelist.version + 1
                """,
                id,
                memberId,
                memberId,
                addedByActor,
                reason,
                ts,
                ts);
    }

    @Override
    public boolean deactivateWhitelist(UUID memberId, Instant now) {
        int rows =
                jdbcTemplate.update(
                        """
                        UPDATE whitelist
                        SET active = false, updated_at = ?, version = version + 1
                        WHERE member_id = ? AND active = true
                        """,
                        Timestamp.from(now),
                        memberId);
        return rows > 0;
    }

    @Override
    public long countActive() {
        Long count =
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(DISTINCT m.telegram_user_id)
                        FROM whitelist w
                        JOIN members m ON m.id = w.member_id
                        WHERE w.active = true
                        """,
                        Long.class);
        return count != null ? count : 0L;
    }

    @Override
    public List<WhitelistEntryRecord> findActiveEntries(int limit, int offset) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        int safeOffset = Math.max(0, offset);
        return jdbcTemplate.query(
                """
                SELECT DISTINCT ON (m.telegram_user_id)
                       m.telegram_user_id,
                       m.current_username,
                       TRIM(COALESCE(m.first_name, '') || ' ' || COALESCE(m.last_name, '')) AS display_name,
                       w.reason,
                       w.updated_at
                FROM whitelist w
                JOIN members m ON m.id = w.member_id
                WHERE w.active = true
                ORDER BY m.telegram_user_id, w.updated_at DESC
                LIMIT ? OFFSET ?
                """,
                (rs, rowNum) -> {
                    String name = rs.getString("display_name");
                    return new WhitelistEntryRecord(
                            rs.getLong("telegram_user_id"),
                            rs.getString("current_username"),
                            name != null && !name.isBlank() ? name : null,
                            rs.getString("reason"),
                            rs.getTimestamp("updated_at").toInstant());
                },
                safeLimit,
                safeOffset);
    }

    @Override
    public void append(NewAuditLog entry) {
        Timestamp ts = Timestamp.from(entry.occurredAt());
        jdbcTemplate.update(
                """
                INSERT INTO admin_audit_log (
                    id, actor_telegram_id, actor_username, actor_role, action,
                    target_member_id, target_telegram_user_id, details, trace_id,
                    occurred_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                """,
                ps -> {
                    ps.setObject(1, entry.id());
                    if (entry.actorTelegramId() != null) {
                        ps.setLong(2, entry.actorTelegramId());
                    } else {
                        ps.setNull(2, Types.BIGINT);
                    }
                    ps.setString(3, entry.actorUsername());
                    ps.setString(4, entry.actorRole());
                    ps.setString(5, entry.action());
                    ps.setObject(6, entry.targetMemberId());
                    if (entry.targetTelegramUserId() != null) {
                        ps.setLong(7, entry.targetTelegramUserId());
                    } else {
                        ps.setNull(7, Types.BIGINT);
                    }
                    ps.setString(8, toJson(entry.details()));
                    ps.setString(9, entry.traceId());
                    ps.setTimestamp(10, ts);
                    ps.setTimestamp(11, ts);
                });
    }

    @Override
    public List<AuditLogEntry> findRecent(int limit) {
        return jdbcTemplate.query(
                """
                SELECT id, actor_telegram_id, actor_username, actor_role, action,
                       target_member_id, target_telegram_user_id, details::text, trace_id, occurred_at
                FROM admin_audit_log
                ORDER BY occurred_at DESC
                LIMIT ?
                """,
                (rs, rowNum) ->
                        new AuditLogEntry(
                                rs.getObject("id", UUID.class),
                                rs.getObject("actor_telegram_id", Long.class),
                                rs.getString("actor_username"),
                                rs.getString("actor_role"),
                                rs.getString("action"),
                                rs.getObject("target_member_id", UUID.class),
                                rs.getObject("target_telegram_user_id", Long.class),
                                rs.getString("details"),
                                rs.getString("trace_id"),
                                rs.getTimestamp("occurred_at").toInstant()),
                limit);
    }

    @Override
    public List<ModerationDecisionView> findDecisionsForMember(UUID memberId) {
        return jdbcTemplate.query(
                """
                SELECT id, decision_type, decided_by_telegram_id, decided_by_actor,
                       reason, is_active_ban, decided_at
                FROM moderation_decisions
                WHERE member_id = ?
                ORDER BY decided_at DESC
                """,
                (rs, rowNum) ->
                        new ModerationDecisionView(
                                rs.getObject("id", UUID.class),
                                rs.getString("decision_type"),
                                rs.getObject("decided_by_telegram_id", Long.class),
                                rs.getString("decided_by_actor"),
                                rs.getString("reason"),
                                rs.getBoolean("is_active_ban"),
                                rs.getTimestamp("decided_at").toInstant()),
                memberId);
    }

    private String toJson(Map<String, Object> details) {
        try {
            return objectMapper.writeValueAsString(details != null ? details : Map.of());
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize audit log details", e);
        }
    }
}
