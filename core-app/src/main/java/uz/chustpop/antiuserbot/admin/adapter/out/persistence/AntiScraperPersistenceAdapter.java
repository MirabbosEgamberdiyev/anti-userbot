package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.admin.application.port.out.AntiScraperRepository;
import uz.chustpop.antiuserbot.admin.domain.CanaryTrap;
import uz.chustpop.antiuserbot.admin.domain.LeakSuspectSummary;
import uz.chustpop.antiuserbot.admin.domain.ScraperWatchlistPattern;

@Component
public class AntiScraperPersistenceAdapter implements AntiScraperRepository {

    private final JdbcTemplate jdbcTemplate;

    public AntiScraperPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private static final RowMapper<CanaryTrap> CANARY_MAPPER =
            (rs, rowNum) ->
                    new CanaryTrap(
                            rs.getObject("id", UUID.class),
                            rs.getObject("monitored_chat_id", UUID.class),
                            rs.getString("canary_code"),
                            rs.getString("message_text"),
                            rs.getBytes("canary_phone_hmac") != null,
                            (Long) rs.getObject("posted_telegram_message_id"),
                            toInstant(rs.getTimestamp("posted_at")),
                            rs.getLong("created_by_telegram_id"),
                            rs.getString("status"),
                            toInstant(rs.getTimestamp("triggered_at")),
                            (Long) rs.getObject("leak_delay_seconds"),
                            rs.getString("reported_source_label"),
                            rs.getString("notes"),
                            toInstant(rs.getTimestamp("created_at")),
                            toInstant(rs.getTimestamp("updated_at")),
                            rs.getLong("version"));

    private static final RowMapper<ScraperWatchlistPattern> WATCHLIST_MAPPER =
            (rs, rowNum) ->
                    new ScraperWatchlistPattern(
                            rs.getObject("id", UUID.class),
                            rs.getObject("monitored_chat_id", UUID.class),
                            rs.getString("pattern_type"),
                            rs.getString("pattern_value"),
                            rs.getString("label"),
                            rs.getString("severity"),
                            rs.getBoolean("active"),
                            (Long) rs.getObject("created_by_telegram_id"),
                            toInstant(rs.getTimestamp("created_at")),
                            toInstant(rs.getTimestamp("updated_at")),
                            rs.getLong("version"));

    public void insertCanaryTrap(
            UUID id,
            UUID monitoredChatId,
            String canaryCode,
            String messageText,
            byte[] phoneEncrypted,
            byte[] phoneHmac,
            long createdByTelegramId,
            String notes,
            Instant now) {
        jdbcTemplate.update(
                """
                INSERT INTO canary_traps (
                    id, monitored_chat_id, canary_code, message_text,
                    canary_phone_encrypted, canary_phone_hmac,
                    posted_at, created_by_telegram_id, status, notes,
                    created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, 0)
                """,
                id,
                monitoredChatId,
                canaryCode,
                messageText,
                phoneEncrypted,
                phoneHmac,
                Timestamp.from(now),
                createdByTelegramId,
                notes,
                Timestamp.from(now),
                Timestamp.from(now));
    }

    public List<CanaryTrap> findCanaryTraps(UUID monitoredChatId, int limit) {
        return jdbcTemplate.query(
                """
                SELECT * FROM canary_traps
                WHERE monitored_chat_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """,
                CANARY_MAPPER,
                monitoredChatId,
                limit);
    }

    public Optional<CanaryTrap> findCanaryById(UUID canaryId) {
        List<CanaryTrap> rows =
                jdbcTemplate.query(
                        "SELECT * FROM canary_traps WHERE id = ? LIMIT 1", CANARY_MAPPER, canaryId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<CanaryTrap> findCanaryByCode(UUID monitoredChatId, String canaryCode) {
        if (canaryCode == null || canaryCode.isBlank()) {
            return Optional.empty();
        }
        String normalized = canaryCode.trim().toUpperCase(Locale.ROOT).replace("-", "");
        List<CanaryTrap> rows =
                jdbcTemplate.query(
                        """
                        SELECT * FROM canary_traps
                        WHERE monitored_chat_id = ?
                          AND replace(upper(canary_code), '-', '') = ?
                        ORDER BY created_at DESC
                        LIMIT 1
                        """,
                        CANARY_MAPPER,
                        monitoredChatId,
                        normalized);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<CanaryTrap> findActiveCanaryByPhoneHmac(
            UUID monitoredChatId, byte[] phoneHmac) {
        if (phoneHmac == null) {
            return Optional.empty();
        }
        List<CanaryTrap> rows =
                jdbcTemplate.query(
                        """
                        SELECT * FROM canary_traps
                        WHERE monitored_chat_id = ?
                          AND canary_phone_hmac = ?
                          AND status = 'ACTIVE'
                        ORDER BY created_at DESC
                        LIMIT 1
                        """,
                        CANARY_MAPPER,
                        monitoredChatId,
                        phoneHmac);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public boolean markCanaryTriggered(
            UUID canaryId, Instant triggeredAt, long leakDelaySeconds, String sourceLabel) {
        int updated =
                jdbcTemplate.update(
                        """
                        UPDATE canary_traps
                        SET status = 'TRIGGERED',
                            triggered_at = COALESCE(triggered_at, ?),
                            leak_delay_seconds = COALESCE(leak_delay_seconds, ?),
                            reported_source_label = COALESCE(NULLIF(?, ''), reported_source_label),
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ? AND status = 'ACTIVE'
                        """,
                        Timestamp.from(triggeredAt),
                        Math.max(0L, leakDelaySeconds),
                        sourceLabel,
                        Timestamp.from(triggeredAt),
                        canaryId);
        return updated > 0;
    }

    public boolean expireCanary(UUID monitoredChatId, UUID canaryId, Instant now) {
        int updated =
                jdbcTemplate.update(
                        """
                        UPDATE canary_traps
                        SET status = 'EXPIRED',
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ? AND monitored_chat_id = ? AND status = 'ACTIVE'
                        """,
                        Timestamp.from(now),
                        canaryId,
                        monitoredChatId);
        return updated > 0;
    }

    public boolean insertLeakCorrelation(
            UUID id,
            UUID monitoredChatId,
            String leakEventRef,
            UUID memberId,
            long telegramUserId,
            String correlationType,
            int scoreContribution,
            Instant observedAt,
            String evidenceNote,
            Instant now) {
        int inserted =
                jdbcTemplate.update(
                        """
                        INSERT INTO leak_suspect_correlations (
                            id, monitored_chat_id, leak_event_ref, member_id,
                            telegram_user_id, correlation_type, score_contribution,
                            observed_at, evidence_note, created_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (monitored_chat_id, leak_event_ref, member_id) DO NOTHING
                        """,
                        id,
                        monitoredChatId,
                        leakEventRef,
                        memberId,
                        telegramUserId,
                        correlationType,
                        scoreContribution,
                        Timestamp.from(observedAt),
                        evidenceNote,
                        Timestamp.from(now));
        return inserted > 0;
    }

    public List<LeakSuspectSummary> findLeakSuspectCandidates(
            UUID monitoredChatId, int minHits, int limit) {
        return jdbcTemplate.query(
                """
                SELECT lsc.member_id,
                       lsc.telegram_user_id,
                       m.current_username,
                       m.first_name,
                       m.last_name,
                       m.has_profile_photo,
                       m.joined_at,
                       (SELECT count(*)::int FROM group_messages gm WHERE gm.member_id = m.id) AS msg_count,
                       count(DISTINCT lsc.leak_event_ref)::int AS leak_hits,
                       COALESCE(SUM(lsc.score_contribution), 0)::int AS total_score,
                       MAX(lsc.observed_at) AS last_observed_at,
                       (ARRAY_AGG(lsc.evidence_note ORDER BY lsc.observed_at DESC))[1] AS latest_note
                FROM leak_suspect_correlations lsc
                JOIN members m ON m.id = lsc.member_id
                WHERE lsc.monitored_chat_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM whitelist w WHERE w.member_id = m.id AND w.active = true
                  )
                GROUP BY lsc.member_id, lsc.telegram_user_id, m.current_username,
                         m.first_name, m.last_name, m.has_profile_photo, m.joined_at, m.id
                HAVING count(DISTINCT lsc.leak_event_ref) >= ?
                ORDER BY leak_hits DESC, total_score DESC, last_observed_at DESC
                LIMIT ?
                """,
                (rs, rowNum) ->
                        new LeakSuspectSummary(
                                rs.getObject("member_id", UUID.class),
                                rs.getLong("telegram_user_id"),
                                rs.getString("current_username"),
                                rs.getString("first_name"),
                                rs.getString("last_name"),
                                (Boolean) rs.getObject("has_profile_photo"),
                                toInstant(rs.getTimestamp("joined_at")),
                                rs.getInt("msg_count"),
                                rs.getInt("leak_hits"),
                                rs.getInt("total_score"),
                                toInstant(rs.getTimestamp("last_observed_at")),
                                rs.getString("latest_note")),
                monitoredChatId,
                Math.max(1, minHits),
                Math.max(1, limit));
    }

    public List<ScraperWatchlistPattern> findWatchlistForChat(UUID monitoredChatId) {
        return jdbcTemplate.query(
                """
                SELECT * FROM scraper_watchlist_patterns
                WHERE monitored_chat_id IS NULL OR monitored_chat_id = ?
                ORDER BY (monitored_chat_id IS NOT NULL) DESC, active DESC, severity ASC, created_at DESC
                """,
                WATCHLIST_MAPPER,
                monitoredChatId);
    }

    public List<ScraperWatchlistPattern> findActiveWatchlistForChat(UUID monitoredChatId) {
        return jdbcTemplate.query(
                """
                SELECT * FROM scraper_watchlist_patterns
                WHERE active = true
                  AND (monitored_chat_id IS NULL OR monitored_chat_id = ?)
                ORDER BY severity ASC
                """,
                WATCHLIST_MAPPER,
                monitoredChatId);
    }

    public Optional<ScraperWatchlistPattern> findWatchlistById(UUID id) {
        List<ScraperWatchlistPattern> rows =
                jdbcTemplate.query(
                        "SELECT * FROM scraper_watchlist_patterns WHERE id = ? LIMIT 1",
                        WATCHLIST_MAPPER,
                        id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insertWatchlistPattern(
            UUID id,
            UUID monitoredChatId,
            String patternType,
            String patternValue,
            String label,
            String severity,
            Long createdByTelegramId,
            Instant now) {
        jdbcTemplate.update(
                """
                INSERT INTO scraper_watchlist_patterns (
                    id, monitored_chat_id, pattern_type, pattern_value,
                    label, severity, active, created_by_telegram_id,
                    created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, true, ?, ?, ?, 0)
                """,
                id,
                monitoredChatId,
                patternType,
                patternValue.toLowerCase(Locale.ROOT),
                label,
                severity,
                createdByTelegramId,
                Timestamp.from(now),
                Timestamp.from(now));
    }

    public boolean toggleWatchlistPattern(UUID id, boolean active, Instant now) {
        return jdbcTemplate.update(
                        """
                        UPDATE scraper_watchlist_patterns
                        SET active = ?, updated_at = ?, version = version + 1
                        WHERE id = ?
                        """,
                        active,
                        Timestamp.from(now),
                        id)
                > 0;
    }

    public boolean deleteWatchlistPattern(UUID id) {
        return jdbcTemplate.update("DELETE FROM scraper_watchlist_patterns WHERE id = ?", id) > 0;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
