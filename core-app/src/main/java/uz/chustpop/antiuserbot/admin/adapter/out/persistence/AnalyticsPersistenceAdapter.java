package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository;

@Repository
public class AnalyticsPersistenceAdapter implements AnalyticsQueryRepository {

    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");

    private final JdbcTemplate jdbcTemplate;

    public AnalyticsPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public RiskDistribution loadRiskDistribution(UUID monitoredChatIdOrNull) {
        String sql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT
                              count(*) FILTER (WHERE ra.risk_level = 'CRITICAL') AS crit,
                              count(*) FILTER (WHERE ra.risk_level = 'HIGH') AS high,
                              count(*) FILTER (WHERE ra.risk_level = 'MEDIUM') AS med,
                              count(*) FILTER (WHERE ra.risk_level = 'LOW') AS low
                          FROM risk_assessments ra
                          JOIN members m ON m.id = ra.member_id
                          WHERE ra.is_current = true
                            AND m.monitored_chat_id = ?
                          """
                        : """
                          SELECT
                              count(*) FILTER (WHERE risk_level = 'CRITICAL') AS crit,
                              count(*) FILTER (WHERE risk_level = 'HIGH') AS high,
                              count(*) FILTER (WHERE risk_level = 'MEDIUM') AS med,
                              count(*) FILTER (WHERE risk_level = 'LOW') AS low
                          FROM risk_assessments
                          WHERE is_current = true
                          """;
        Object[] args =
                monitoredChatIdOrNull != null
                        ? new Object[] {monitoredChatIdOrNull}
                        : new Object[0];
        return jdbcTemplate.queryForObject(
                sql,
                (rs, rowNum) ->
                        new RiskDistribution(
                                rs.getLong("crit"),
                                rs.getLong("high"),
                                rs.getLong("med"),
                                rs.getLong("low")),
                args);
    }

    @Override
    public List<DailyTrendBucket> loadDailyTrends(
            UUID monitoredChatIdOrNull, int days, Instant now) {
        int clamped = Math.max(1, Math.min(days, 30));
        LocalDate endDay = now.atZone(TASHKENT_ZONE).toLocalDate();
        LocalDate startDay = endDay.minusDays(clamped - 1L);
        Instant startInstant = startDay.atStartOfDay(TASHKENT_ZONE).toInstant();

        Map<String, long[]> buckets = new LinkedHashMap<>();
        for (int i = 0; i < clamped; i++) {
            buckets.put(startDay.plusDays(i).toString(), new long[5]);
        }

        String alertSql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT to_char(a.created_at AT TIME ZONE 'Asia/Tashkent', 'YYYY-MM-DD') AS day,
                                 count(*) AS cnt
                          FROM admin_alerts a
                          JOIN members m ON m.id = a.member_id
                          WHERE a.created_at >= ?
                            AND m.monitored_chat_id = ?
                          GROUP BY 1
                          """
                        : """
                          SELECT to_char(created_at AT TIME ZONE 'Asia/Tashkent', 'YYYY-MM-DD') AS day,
                                 count(*) AS cnt
                          FROM admin_alerts
                          WHERE created_at >= ?
                          GROUP BY 1
                          """;
        Object[] alertArgs =
                monitoredChatIdOrNull != null
                        ? new Object[] {Timestamp.from(startInstant), monitoredChatIdOrNull}
                        : new Object[] {Timestamp.from(startInstant)};
        jdbcTemplate.query(
                alertSql,
                rs -> {
                    long[] row = buckets.get(rs.getString("day"));
                    if (row != null) {
                        row[0] = rs.getLong("cnt");
                    }
                },
                alertArgs);

        String decSql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT to_char(d.decided_at AT TIME ZONE 'Asia/Tashkent', 'YYYY-MM-DD') AS day,
                                 count(*) FILTER (WHERE d.decision_type = 'BAN') AS bans,
                                 count(*) FILTER (WHERE d.decision_type = 'MUTE') AS mutes,
                                 count(*) FILTER (WHERE d.decision_type = 'KICK') AS kicks,
                                 count(*) FILTER (WHERE d.decision_type = 'FALSE_POSITIVE') AS fps
                          FROM moderation_decisions d
                          JOIN members m ON m.id = d.member_id
                          WHERE d.decided_at >= ?
                            AND m.monitored_chat_id = ?
                          GROUP BY 1
                          """
                        : """
                          SELECT to_char(decided_at AT TIME ZONE 'Asia/Tashkent', 'YYYY-MM-DD') AS day,
                                 count(*) FILTER (WHERE decision_type = 'BAN') AS bans,
                                 count(*) FILTER (WHERE decision_type = 'MUTE') AS mutes,
                                 count(*) FILTER (WHERE decision_type = 'KICK') AS kicks,
                                 count(*) FILTER (WHERE decision_type = 'FALSE_POSITIVE') AS fps
                          FROM moderation_decisions
                          WHERE decided_at >= ?
                          GROUP BY 1
                          """;
        Object[] decArgs =
                monitoredChatIdOrNull != null
                        ? new Object[] {Timestamp.from(startInstant), monitoredChatIdOrNull}
                        : new Object[] {Timestamp.from(startInstant)};
        jdbcTemplate.query(
                decSql,
                rs -> {
                    long[] row = buckets.get(rs.getString("day"));
                    if (row != null) {
                        row[1] = rs.getLong("bans");
                        row[2] = rs.getLong("mutes");
                        row[3] = rs.getLong("kicks");
                        row[4] = rs.getLong("fps");
                    }
                },
                decArgs);

        List<DailyTrendBucket> result = new ArrayList<>(buckets.size());
        buckets.forEach(
                (day, counts) ->
                        result.add(
                                new DailyTrendBucket(
                                        day, counts[0], counts[1], counts[2], counts[3],
                                        counts[4])));
        return result;
    }

    @Override
    public Map<String, Long> loadDecisionBreakdown(
            UUID monitoredChatIdOrNull, Instant from, Instant to) {
        Map<String, Long> map = new LinkedHashMap<>();
        for (String key :
                List.of("BAN", "UNBAN", "MUTE", "UNMUTE", "KICK", "WATCH", "FALSE_POSITIVE")) {
            map.put(key, 0L);
        }
        String sql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT d.decision_type, count(*) AS cnt
                          FROM moderation_decisions d
                          JOIN members m ON m.id = d.member_id
                          WHERE d.decided_at >= ? AND d.decided_at <= ?
                            AND m.monitored_chat_id = ?
                          GROUP BY d.decision_type
                          """
                        : """
                          SELECT decision_type, count(*) AS cnt
                          FROM moderation_decisions
                          WHERE decided_at >= ? AND decided_at <= ?
                          GROUP BY decision_type
                          """;
        Object[] args =
                monitoredChatIdOrNull != null
                        ? new Object[] {
                            Timestamp.from(from), Timestamp.from(to), monitoredChatIdOrNull
                        }
                        : new Object[] {Timestamp.from(from), Timestamp.from(to)};
        jdbcTemplate.query(
                sql,
                rs -> {
                    map.put(rs.getString("decision_type"), rs.getLong("cnt"));
                },
                args);
        return map;
    }

    @Override
    public List<TopExternalSourceMatch> loadTopExternalSources(
            UUID monitoredChatIdOrNull, Instant from, Instant to, int limit) {
        int clamped = Math.max(1, Math.min(limit, 20));
        String sql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT es.id, es.title, es.username, es.status, count(lm.id) AS matches
                          FROM external_sources es
                          LEFT JOIN leak_matches lm
                                 ON lm.external_source_id = es.id
                                AND lm.created_at >= ? AND lm.created_at <= ?
                          LEFT JOIN group_messages gm ON gm.id = lm.group_message_id
                          WHERE (es.monitored_chat_id IS NULL OR es.monitored_chat_id = ?)
                            AND (lm.id IS NULL OR gm.monitored_chat_id = ?)
                          GROUP BY es.id, es.title, es.username, es.status
                          ORDER BY matches DESC, es.created_at DESC
                          LIMIT ?
                          """
                        : """
                          SELECT es.id, es.title, es.username, es.status, count(lm.id) AS matches
                          FROM external_sources es
                          LEFT JOIN leak_matches lm
                                 ON lm.external_source_id = es.id
                                AND lm.created_at >= ? AND lm.created_at <= ?
                          GROUP BY es.id, es.title, es.username, es.status
                          ORDER BY matches DESC, es.created_at DESC
                          LIMIT ?
                          """;
        Object[] args =
                monitoredChatIdOrNull != null
                        ? new Object[] {
                            Timestamp.from(from),
                            Timestamp.from(to),
                            monitoredChatIdOrNull,
                            monitoredChatIdOrNull,
                            clamped
                        }
                        : new Object[] {Timestamp.from(from), Timestamp.from(to), clamped};
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) ->
                        new TopExternalSourceMatch(
                                rs.getObject("id", UUID.class),
                                rs.getString("title"),
                                rs.getString("username"),
                                rs.getString("status"),
                                rs.getLong("matches")),
                args);
    }

    @Override
    public List<RecentModerationItem> loadRecentModeration(UUID monitoredChatIdOrNull, int limit) {
        int clamped = Math.max(1, Math.min(limit, 30));
        String sql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT d.id, m.monitored_chat_id, m.telegram_user_id,
                                 m.current_username,
                                 NULLIF(trim(COALESCE(m.first_name,'') || ' ' || COALESCE(m.last_name,'')), '') AS display_name,
                                 d.decision_type, d.decided_by_actor, d.reason, d.decided_at
                          FROM moderation_decisions d
                          JOIN members m ON m.id = d.member_id
                          WHERE m.monitored_chat_id = ?
                          ORDER BY d.decided_at DESC
                          LIMIT ?
                          """
                        : """
                          SELECT d.id, m.monitored_chat_id, m.telegram_user_id,
                                 m.current_username,
                                 NULLIF(trim(COALESCE(m.first_name,'') || ' ' || COALESCE(m.last_name,'')), '') AS display_name,
                                 d.decision_type, d.decided_by_actor, d.reason, d.decided_at
                          FROM moderation_decisions d
                          JOIN members m ON m.id = d.member_id
                          ORDER BY d.decided_at DESC
                          LIMIT ?
                          """;
        Object[] args =
                monitoredChatIdOrNull != null
                        ? new Object[] {monitoredChatIdOrNull, clamped}
                        : new Object[] {clamped};
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) ->
                        new RecentModerationItem(
                                rs.getObject("id", UUID.class),
                                rs.getObject("monitored_chat_id", UUID.class),
                                rs.getLong("telegram_user_id"),
                                rs.getString("current_username"),
                                rs.getString("display_name"),
                                rs.getString("decision_type"),
                                rs.getString("decided_by_actor"),
                                rs.getString("reason"),
                                toInstant(rs.getTimestamp("decided_at"))),
                args);
    }

    @Override
    public List<DigestSuspectRow> loadDigestSuspects(
            UUID monitoredChatIdOrNull, Instant since, int limit) {
        int clamped = Math.max(1, Math.min(limit, 50));
        String sql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT m.telegram_user_id, m.current_username,
                                 NULLIF(trim(COALESCE(m.first_name,'') || ' ' || COALESCE(m.last_name,'')), '') AS display_name,
                                 ra.risk_level, ra.risk_score, ra.explanation, ra.assessed_at
                          FROM risk_assessments ra
                          JOIN members m ON m.id = ra.member_id
                          WHERE ra.is_current = true
                            AND ra.risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL')
                            AND ra.assessed_at >= ?
                            AND m.monitored_chat_id = ?
                          ORDER BY CASE ra.risk_level
                                       WHEN 'CRITICAL' THEN 1
                                       WHEN 'HIGH' THEN 2
                                       ELSE 3 END,
                                   ra.assessed_at DESC
                          LIMIT ?
                          """
                        : """
                          SELECT m.telegram_user_id, m.current_username,
                                 NULLIF(trim(COALESCE(m.first_name,'') || ' ' || COALESCE(m.last_name,'')), '') AS display_name,
                                 ra.risk_level, ra.risk_score, ra.explanation, ra.assessed_at
                          FROM risk_assessments ra
                          JOIN members m ON m.id = ra.member_id
                          WHERE ra.is_current = true
                            AND ra.risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL')
                            AND ra.assessed_at >= ?
                          ORDER BY CASE ra.risk_level
                                       WHEN 'CRITICAL' THEN 1
                                       WHEN 'HIGH' THEN 2
                                       ELSE 3 END,
                                   ra.assessed_at DESC
                          LIMIT ?
                          """;
        Object[] args =
                monitoredChatIdOrNull != null
                        ? new Object[] {Timestamp.from(since), monitoredChatIdOrNull, clamped}
                        : new Object[] {Timestamp.from(since), clamped};
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) ->
                        new DigestSuspectRow(
                                rs.getLong("telegram_user_id"),
                                rs.getString("current_username"),
                                rs.getString("display_name"),
                                rs.getString("risk_level"),
                                rs.getInt("risk_score"),
                                rs.getString("explanation"),
                                toInstant(rs.getTimestamp("assessed_at"))),
                args);
    }

    @Override
    public long countLeakMatches(UUID monitoredChatIdOrNull, Instant from, Instant to) {
        String sql =
                monitoredChatIdOrNull != null
                        ? """
                          SELECT count(*)
                          FROM leak_matches lm
                          JOIN group_messages gm ON gm.id = lm.group_message_id
                          WHERE lm.created_at >= ? AND lm.created_at <= ?
                            AND gm.monitored_chat_id = ?
                          """
                        : """
                          SELECT count(*)
                          FROM leak_matches
                          WHERE created_at >= ? AND created_at <= ?
                          """;
        Object[] args =
                monitoredChatIdOrNull != null
                        ? new Object[] {
                            Timestamp.from(from), Timestamp.from(to), monitoredChatIdOrNull
                        }
                        : new Object[] {Timestamp.from(from), Timestamp.from(to)};
        Long count = jdbcTemplate.queryForObject(sql, Long.class, args);
        return count != null ? count : 0L;
    }

    private static final String EXPORT_MEMBERS_SQL =
            """
            SELECT m.telegram_user_id,
                   m.current_username,
                   NULLIF(trim(COALESCE(m.first_name,'') || ' ' || COALESCE(m.last_name,'')), '') AS display_name,
                   m.membership_status,
                   ra.risk_level,
                   ra.risk_score,
                   COALESCE(m.message_count, 0) AS msg_count,
                   EXISTS(SELECT 1 FROM whitelist w WHERE w.member_id = m.id AND w.active = true) AS is_whitelisted,
                   m.joined_at,
                   m.last_seen_at
            FROM members m
            LEFT JOIN risk_assessments ra ON ra.member_id = m.id AND ra.is_current = true
            WHERE m.monitored_chat_id = ?
            ORDER BY m.last_seen_at DESC
            LIMIT ?
            """;

    @Override
    public List<ExportableMemberRow> loadMembersForExport(UUID monitoredChatId, int maxRows) {
        int clamped = Math.max(1, Math.min(maxRows, 25_000));
        List<ExportableMemberRow> rows = new ArrayList<>();
        streamMembersForExport(monitoredChatId, clamped, rows::add);
        return rows;
    }

    @Override
    public long streamMembersForExport(
            UUID monitoredChatId, int maxRows, Consumer<ExportableMemberRow> rowConsumer) {
        int clamped = Math.max(1, Math.min(maxRows, 25_000));
        AtomicLong count = new AtomicLong(0L);
        jdbcTemplate.query(
                con -> {
                    var ps = con.prepareStatement(EXPORT_MEMBERS_SQL);
                    ps.setFetchSize(500);
                    ps.setObject(1, monitoredChatId);
                    ps.setInt(2, clamped);
                    return ps;
                },
                rs -> {
                    rowConsumer.accept(
                            new ExportableMemberRow(
                                    rs.getLong("telegram_user_id"),
                                    rs.getString("current_username"),
                                    rs.getString("display_name"),
                                    rs.getString("membership_status"),
                                    rs.getString("risk_level"),
                                    (Integer) rs.getObject("risk_score"),
                                    rs.getInt("msg_count"),
                                    rs.getBoolean("is_whitelisted"),
                                    toInstant(rs.getTimestamp("joined_at")),
                                    toInstant(rs.getTimestamp("last_seen_at"))));
                    count.incrementAndGet();
                });
        return count.get();
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
