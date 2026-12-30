package uz.chustpop.antiuserbot.monitoring.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort;

@Component
public class AntiScraperMonitoringQueryAdapter implements AntiScraperLookupPort {

    private final JdbcTemplate jdbcTemplate;

    public AntiScraperMonitoringQueryAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private static final RowMapper<GroupMessageRef> MSG_REF_MAPPER =
            (rs, rowNum) ->
                    new GroupMessageRef(
                            rs.getObject("gm_id", UUID.class),
                            rs.getObject("monitored_chat_id", UUID.class),
                            rs.getLong("chat_id"),
                            rs.getString("chat_title"),
                            rs.getString("chat_username"),
                            rs.getLong("message_id"),
                            rs.getObject("member_id", UUID.class),
                            (Long) rs.getObject("telegram_user_id"),
                            rs.getString("author_username"),
                            rs.getString("author_name"),
                            rs.getString("masked_text"),
                            toInstant(rs.getTimestamp("sent_at")),
                            rs.getString("route"),
                            rs.getBytes("phone_hmac"),
                            (Long) rs.getObject("simhash"),
                            rs.getBytes("normalized_text_hash"));

    private static final String BASE_MSG_SQL =
            """
            SELECT gm.id AS gm_id,
                   gm.monitored_chat_id,
                   gm.chat_id,
                   COALESCE(mc.title, 'Kuzatilayotgan guruh') AS chat_title,
                   mc.username AS chat_username,
                   gm.message_id,
                   gm.member_id,
                   gm.telegram_user_id,
                   m.current_username AS author_username,
                   NULLIF(trim(COALESCE(m.first_name, '') || ' ' || COALESCE(m.last_name, '')), '') AS author_name,
                   gm.masked_text,
                   gm.sent_at,
                   af.route,
                   af.phone_hmac,
                   af.simhash,
                   af.normalized_text_hash
            FROM group_messages gm
            LEFT JOIN monitored_chats mc ON mc.id = gm.monitored_chat_id
            LEFT JOIN members m ON m.id = gm.member_id
            LEFT JOIN ad_fingerprints af ON af.group_message_id = gm.id
            """;

    @Override
    public Optional<GroupMessageRef> findGroupMessageByTelegramMessageId(
            UUID monitoredChatId, long telegramMessageId) {
        if (monitoredChatId == null) {
            return Optional.empty();
        }
        List<GroupMessageRef> rows =
                jdbcTemplate.query(
                        BASE_MSG_SQL
                                + " WHERE gm.monitored_chat_id = ? AND gm.message_id = ? LIMIT 1",
                        MSG_REF_MAPPER,
                        monitoredChatId,
                        telegramMessageId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Override
    public Optional<GroupMessageRef> findGroupMessageByChatUsernameAndMessageId(
            String chatUsername, long telegramMessageId) {
        if (chatUsername == null || chatUsername.isBlank()) {
            return Optional.empty();
        }
        String clean = chatUsername.startsWith("@") ? chatUsername.substring(1) : chatUsername;
        List<GroupMessageRef> rows =
                jdbcTemplate.query(
                        BASE_MSG_SQL
                                + " WHERE lower(mc.username) = lower(?) AND gm.message_id = ? LIMIT 1",
                        MSG_REF_MAPPER,
                        clean,
                        telegramMessageId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Override
    public Optional<GroupMessageRef> findGroupMessageById(UUID groupMessageId) {
        if (groupMessageId == null) {
            return Optional.empty();
        }
        List<GroupMessageRef> rows =
                jdbcTemplate.query(
                        BASE_MSG_SQL + " WHERE gm.id = ? LIMIT 1", MSG_REF_MAPPER, groupMessageId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Override
    public List<SilentJoinerRow> findRecentSilentJoiners(
            UUID monitoredChatId, Instant leakAt, int windowHours, int limit) {
        if (monitoredChatId == null || leakAt == null || limit <= 0) {
            return List.of();
        }
        Instant windowStart = leakAt.minus(Duration.ofHours(Math.max(1, windowHours)));
        return jdbcTemplate.query(
                """
                SELECT m.id, m.telegram_user_id, m.current_username, m.first_name, m.last_name,
                       m.has_profile_photo, m.joined_at,
                       (SELECT count(*)::int FROM group_messages gm WHERE gm.member_id = m.id) AS msg_count,
                       m.membership_status
                FROM members m
                WHERE m.monitored_chat_id = ?
                  AND m.membership_status IN ('MEMBER', 'RESTRICTED')
                  AND m.joined_at IS NOT NULL
                  AND m.joined_at >= ?
                  AND m.joined_at <= ?
                  AND NOT EXISTS (
                      SELECT 1 FROM whitelist w WHERE w.member_id = m.id AND w.active = true
                  )
                  AND (SELECT count(*) FROM group_messages gm WHERE gm.member_id = m.id) <= 1
                ORDER BY m.joined_at DESC
                LIMIT ?
                """,
                (rs, rowNum) ->
                        new SilentJoinerRow(
                                rs.getObject("id", UUID.class),
                                rs.getLong("telegram_user_id"),
                                rs.getString("current_username"),
                                rs.getString("first_name"),
                                rs.getString("last_name"),
                                (Boolean) rs.getObject("has_profile_photo"),
                                toInstant(rs.getTimestamp("joined_at")),
                                rs.getInt("msg_count"),
                                rs.getString("membership_status")),
                monitoredChatId,
                Timestamp.from(windowStart),
                Timestamp.from(leakAt),
                limit);
    }

    @Override
    public List<CrossGroupSilentMemberRow> findCrossGroupSilentMembers(
            List<UUID> chatIds, int limit) {
        if (chatIds == null || chatIds.size() < 2 || limit <= 0) {
            return List.of();
        }
        String placeholders = String.join(",", chatIds.stream().map(id -> "?").toList());
        String sql =
                """
                WITH scoped AS (
                    SELECT m.telegram_user_id,
                           m.monitored_chat_id,
                           COALESCE(mc.title, 'Noma''lum guruh') AS chat_title,
                           m.current_username,
                           m.first_name,
                           m.last_name,
                           m.has_profile_photo,
                           m.joined_at,
                           (SELECT count(*)::int FROM group_messages gm WHERE gm.member_id = m.id) AS msg_count
                    FROM members m
                    JOIN monitored_chats mc ON mc.id = m.monitored_chat_id
                    WHERE m.monitored_chat_id IN (%s)
                      AND m.membership_status IN ('MEMBER', 'RESTRICTED')
                      AND NOT EXISTS (
                          SELECT 1 FROM whitelist w WHERE w.member_id = m.id AND w.active = true
                      )
                )
                SELECT telegram_user_id,
                       MAX(current_username) AS username,
                       MAX(first_name) AS first_name,
                       MAX(last_name) AS last_name,
                       bool_or(COALESCE(has_profile_photo, false)) AS has_photo,
                       count(DISTINCT monitored_chat_id)::int AS shared_chats,
                       string_agg(DISTINCT chat_title, ' || ') AS titles,
                       COALESCE(SUM(msg_count), 0)::int AS total_msgs,
                       MIN(joined_at) AS min_joined,
                       MAX(joined_at) AS max_joined
                FROM scoped
                GROUP BY telegram_user_id
                HAVING count(DISTINCT monitored_chat_id) >= 2
                   AND COALESCE(SUM(msg_count), 0) = 0
                ORDER BY shared_chats DESC, max_joined DESC NULLS LAST
                LIMIT ?
                """
                        .formatted(placeholders);
        List<Object> args = new ArrayList<>(chatIds);
        args.add(limit);
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> {
                    String titlesRaw = rs.getString("titles");
                    List<String> titles =
                            titlesRaw != null && !titlesRaw.isBlank()
                                    ? Arrays.asList(titlesRaw.split(" \\|\\| "))
                                    : List.of();
                    return new CrossGroupSilentMemberRow(
                            rs.getLong("telegram_user_id"),
                            rs.getString("username"),
                            rs.getString("first_name"),
                            rs.getString("last_name"),
                            (Boolean) rs.getObject("has_photo"),
                            rs.getInt("shared_chats"),
                            titles,
                            rs.getInt("total_msgs"),
                            toInstant(rs.getTimestamp("min_joined")),
                            toInstant(rs.getTimestamp("max_joined")));
                },
                args.toArray());
    }

    @Override
    public List<CandidateGroupAdRow> findRecentGroupMessagesForMatch(
            UUID monitoredChatId, Instant from, Instant to, int limit) {
        if (monitoredChatId == null || limit <= 0) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT gm.id AS gm_id,
                       gm.monitored_chat_id,
                       gm.message_id,
                       gm.member_id,
                       gm.telegram_user_id,
                       m.current_username AS author_username,
                       NULLIF(trim(COALESCE(m.first_name, '') || ' ' || COALESCE(m.last_name, '')), '') AS author_name,
                       gm.masked_text,
                       af.route,
                       af.phone_hmac,
                       af.simhash,
                       af.normalized_text_hash,
                       gm.sent_at
                FROM group_messages gm
                LEFT JOIN members m ON m.id = gm.member_id
                LEFT JOIN ad_fingerprints af ON af.group_message_id = gm.id
                WHERE gm.monitored_chat_id = ?
                  AND gm.sent_at >= ?
                  AND gm.sent_at <= ?
                  AND gm.masked_text IS NOT NULL
                ORDER BY gm.sent_at DESC
                LIMIT ?
                """,
                (rs, rowNum) ->
                        new CandidateGroupAdRow(
                                rs.getObject("gm_id", UUID.class),
                                rs.getObject("monitored_chat_id", UUID.class),
                                rs.getLong("message_id"),
                                rs.getObject("member_id", UUID.class),
                                (Long) rs.getObject("telegram_user_id"),
                                rs.getString("author_username"),
                                rs.getString("author_name"),
                                rs.getString("masked_text"),
                                rs.getString("route"),
                                rs.getBytes("phone_hmac"),
                                (Long) rs.getObject("simhash"),
                                rs.getBytes("normalized_text_hash"),
                                toInstant(rs.getTimestamp("sent_at"))),
                monitoredChatId,
                Timestamp.from(from),
                Timestamp.from(to),
                limit);
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
