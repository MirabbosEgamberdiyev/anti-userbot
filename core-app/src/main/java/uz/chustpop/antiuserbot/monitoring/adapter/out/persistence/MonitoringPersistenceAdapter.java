package uz.chustpop.antiuserbot.monitoring.adapter.out.persistence;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberPage;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberStats;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberSummary;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.MemberDirectoryFilter;
import uz.chustpop.antiuserbot.monitoring.application.port.out.GroupMessageRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.ProcessedUpdateRepository;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Repository
public class MonitoringPersistenceAdapter
        implements ProcessedUpdateRepository, MemberRepository, GroupMessageRepository {

    private static final RowMapper<MemberProfile> MEMBER_MAPPER =
            (rs, rowNum) -> {
                Timestamp joinedTs = rs.getTimestamp("joined_at");
                Timestamp mutedTs = rs.getTimestamp("muted_until");
                return new MemberProfile(
                        rs.getObject("id", UUID.class),
                        rs.getObject("monitored_chat_id", UUID.class),
                        rs.getLong("telegram_user_id"),
                        rs.getString("current_username"),
                        rs.getString("first_name"),
                        rs.getString("last_name"),
                        rs.getString("bio"),
                        rs.getObject("has_profile_photo", Boolean.class),
                        joinedTs != null ? joinedTs.toInstant() : null,
                        MembershipStatus.valueOf(rs.getString("membership_status")),
                        rs.getInt("message_count"),
                        mutedTs != null ? mutedTs.toInstant() : null,
                        rs.getTimestamp("first_seen_at").toInstant(),
                        rs.getTimestamp("last_seen_at").toInstant());
            };

    private static final RowMapper<ChatMemberSummary> DIRECTORY_MAPPER =
            (rs, rowNum) -> {
                Timestamp joinedTs = rs.getTimestamp("joined_at");
                Timestamp mutedTs = rs.getTimestamp("muted_until");
                Timestamp lastSeenTs = rs.getTimestamp("last_seen_at");
                return new ChatMemberSummary(
                        rs.getObject("id", UUID.class),
                        rs.getObject("monitored_chat_id", UUID.class),
                        rs.getLong("telegram_user_id"),
                        rs.getString("current_username"),
                        rs.getString("first_name"),
                        rs.getString("last_name"),
                        rs.getString("bio"),
                        rs.getObject("has_profile_photo", Boolean.class),
                        rs.getString("membership_status"),
                        rs.getInt("message_count"),
                        joinedTs != null ? joinedTs.toInstant() : null,
                        lastSeenTs != null ? lastSeenTs.toInstant() : null,
                        mutedTs != null ? mutedTs.toInstant() : null,
                        rs.getString("risk_level"),
                        rs.getObject("risk_score", Integer.class),
                        rs.getString("risk_explanation"),
                        rs.getBoolean("whitelisted"));
            };

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public MonitoringPersistenceAdapter(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Override
    public boolean markIfNew(long updateId, String updateType, Instant receivedAt) {
        int inserted =
                jdbcTemplate.update(
                        """
                INSERT INTO processed_updates (update_id, update_type, received_at, created_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (update_id) DO NOTHING
                """,
                        updateId,
                        updateType,
                        Timestamp.from(receivedAt),
                        Timestamp.from(receivedAt));
        return inserted > 0;
    }

    @Override
    @Transactional
    public MemberProfile upsertMember(UpsertMemberCommand cmd) {
        UUID chatId = cmd.monitoredChatId();
        Optional<MemberProfile> existingBefore =
                chatId != null
                        ? findByChatAndTelegramUserId(chatId, cmd.telegramUserId())
                        : findByTelegramUserId(cmd.telegramUserId());
        UUID candidateId =
                existingBefore.map(MemberProfile::id).orElseGet(() -> UuidV7.generate(clock));
        Instant now = clock.instant();
        Timestamp seenTs = Timestamp.from(cmd.seenAt());
        Timestamp joinedTs = cmd.joinedAt() != null ? Timestamp.from(cmd.joinedAt()) : null;
        int initialMsgCount = cmd.incrementMessageCount() ? 1 : 0;

        MembershipStatus initialStatus =
                cmd.statusIfKnown() != null ? cmd.statusIfKnown() : MembershipStatus.UNKNOWN;

        String conflictClause =
                chatId != null
                        ? "ON CONFLICT (monitored_chat_id, telegram_user_id) WHERE monitored_chat_id IS NOT NULL DO UPDATE SET"
                        : "ON CONFLICT (telegram_user_id) WHERE monitored_chat_id IS NULL DO UPDATE SET";

        MemberProfile current =
                jdbcTemplate.queryForObject(
                        """
                INSERT INTO members (
                    id, monitored_chat_id, telegram_user_id, current_username, first_name, last_name,
                    bio, has_profile_photo, joined_at, membership_status, message_count,
                    first_seen_at, last_seen_at, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """
                                + conflictClause
                                + """
                    current_username = CASE WHEN CAST(? AS boolean)
                        THEN EXCLUDED.current_username
                        ELSE COALESCE(EXCLUDED.current_username, members.current_username) END,
                    first_name = CASE WHEN CAST(? AS boolean) AND EXCLUDED.first_name IS NOT NULL
                        THEN EXCLUDED.first_name
                        ELSE COALESCE(EXCLUDED.first_name, members.first_name) END,
                    last_name = CASE WHEN CAST(? AS boolean)
                        THEN EXCLUDED.last_name
                        ELSE COALESCE(EXCLUDED.last_name, members.last_name) END,
                    bio = COALESCE(EXCLUDED.bio, members.bio),
                    has_profile_photo =
                        COALESCE(EXCLUDED.has_profile_photo, members.has_profile_photo),
                    joined_at = COALESCE(EXCLUDED.joined_at, members.joined_at),
                    membership_status = CASE
                        WHEN EXCLUDED.membership_status = 'UNKNOWN' THEN members.membership_status
                        WHEN CAST(? AS boolean)
                             AND members.membership_status IN ('MEMBER', 'ADMIN', 'CREATOR', 'RESTRICTED')
                            THEN members.membership_status
                        ELSE EXCLUDED.membership_status
                    END,
                    message_count = members.message_count + ?,
                    last_seen_at = GREATEST(members.last_seen_at, EXCLUDED.last_seen_at),
                    updated_at = EXCLUDED.updated_at,
                    version = members.version + 1
                RETURNING *
                """,
                        MEMBER_MAPPER,
                        candidateId,
                        chatId,
                        cmd.telegramUserId(),
                        cmd.username(),
                        cmd.firstName(),
                        cmd.lastName(),
                        cmd.bio(),
                        cmd.hasProfilePhoto(),
                        joinedTs,
                        initialStatus.name(),
                        initialMsgCount,
                        seenTs,
                        seenTs,
                        Timestamp.from(now),
                        Timestamp.from(now),
                        cmd.profileAuthoritative(),
                        cmd.profileAuthoritative(),
                        cmd.profileAuthoritative(),
                        cmd.statusInferred(),
                        initialMsgCount);
        if (current == null) {
            throw new IllegalStateException("Member missing after upsert");
        }

        trackUsernameChange(
                existingBefore.orElse(null),
                current,
                cmd.username(),
                cmd.profileAuthoritative(),
                cmd.seenAt(),
                now);
        return current;
    }

    private void trackUsernameChange(
            MemberProfile previous,
            MemberProfile current,
            String newUsername,
            boolean authoritative,
            Instant seenAt,
            Instant now) {
        String prevUsername = previous != null ? previous.currentUsername() : null;
        if (newUsername == null || newUsername.isBlank()) {
            if (authoritative && prevUsername != null && !prevUsername.isBlank()) {
                jdbcTemplate.update(
                        """
                        UPDATE member_username_history
                        SET seen_until = ?
                        WHERE member_id = ? AND username = ? AND seen_until IS NULL
                        """,
                        Timestamp.from(seenAt),
                        current.id(),
                        prevUsername);
            }
            return;
        }
        if (previous != null && Objects.equals(prevUsername, newUsername)) {
            return;
        }
        if (prevUsername != null && !prevUsername.isBlank()) {
            jdbcTemplate.update(
                    """
                    UPDATE member_username_history
                    SET seen_until = ?
                    WHERE member_id = ? AND username = ? AND seen_until IS NULL
                    """,
                    Timestamp.from(seenAt),
                    current.id(),
                    prevUsername);
        }
        jdbcTemplate.update(
                """
                INSERT INTO member_username_history (id, member_id, username, seen_from, seen_until, created_at)
                VALUES (?, ?, ?, ?, NULL, ?)
                ON CONFLICT (member_id, username, seen_from) DO NOTHING
                """,
                UuidV7.generate(clock),
                current.id(),
                newUsername,
                Timestamp.from(seenAt),
                Timestamp.from(now));
    }

    @Override
    public Optional<MemberProfile> findByTelegramUserId(long telegramUserId) {
        List<MemberProfile> rows =
                jdbcTemplate.query(
                        """
                        SELECT * FROM members
                        WHERE telegram_user_id = ?
                        ORDER BY last_seen_at DESC
                        LIMIT 1
                        """,
                        MEMBER_MAPPER,
                        telegramUserId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<MemberProfile> findByChatAndTelegramUserId(
            UUID monitoredChatId, long telegramUserId) {
        if (monitoredChatId == null) {
            return findByTelegramUserId(telegramUserId);
        }
        List<MemberProfile> rows =
                jdbcTemplate.query(
                        """
                        SELECT * FROM members
                        WHERE monitored_chat_id = ? AND telegram_user_id = ?
                        """,
                        MEMBER_MAPPER,
                        monitoredChatId,
                        telegramUserId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<MemberProfile> findByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        String normalized = username.startsWith("@") ? username.substring(1) : username;
        List<MemberProfile> rows =
                jdbcTemplate.query(
                        "SELECT * FROM members WHERE lower(current_username) = lower(?)"
                                + " ORDER BY last_seen_at DESC LIMIT 1",
                        MEMBER_MAPPER,
                        normalized);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<MemberProfile> findById(UUID memberId) {
        List<MemberProfile> rows =
                jdbcTemplate.query("SELECT * FROM members WHERE id = ?", MEMBER_MAPPER, memberId);
        return rows.stream().findFirst();
    }

    @Override
    public List<String> findUsernameHistory(UUID memberId) {
        return jdbcTemplate.queryForList(
                """
                SELECT username FROM member_username_history
                WHERE member_id = ?
                ORDER BY seen_from DESC
                """,
                String.class,
                memberId);
    }

    @Override
    public long countJoinersSince(Instant since) {
        Long count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM members WHERE joined_at >= ?",
                        Long.class,
                        Timestamp.from(since));
        return count != null ? count : 0L;
    }

    @Override
    public void updateStatus(UUID memberId, MembershipStatus status, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE members
                SET membership_status = ?, updated_at = ?, version = version + 1
                WHERE id = ?
                """,
                status.name(),
                Timestamp.from(now),
                memberId);
    }

    @Override
    public void updateMutedStatus(
            UUID memberId, MembershipStatus status, Instant mutedUntil, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE members
                SET membership_status = ?, muted_until = ?, updated_at = ?, version = version + 1
                WHERE id = ?
                """,
                status.name(),
                mutedUntil != null ? Timestamp.from(mutedUntil) : null,
                Timestamp.from(now),
                memberId);
    }

    @Override
    public void forgetMemberships(Instant now) {
        jdbcTemplate.update(
                """
                UPDATE members
                SET membership_status = 'UNKNOWN', joined_at = NULL, updated_at = ?,
                    version = version + 1
                WHERE membership_status <> 'UNKNOWN' OR joined_at IS NOT NULL
                """,
                Timestamp.from(now));
    }

    @Override
    public ChatMemberPage listChatMembers(MemberDirectoryFilter filter, Instant now) {
        int limit = Math.max(1, Math.min(filter.limit(), 100));
        CursorKey cursorKey = decodeCursor(filter.cursor());
        StringBuilder sql =
                new StringBuilder(
                        """
                        SELECT m.id, m.monitored_chat_id, m.telegram_user_id, m.current_username,
                               m.first_name, m.last_name, m.bio, m.has_profile_photo,
                               m.membership_status, m.message_count, m.joined_at, m.last_seen_at,
                               m.muted_until,
                               r.risk_level, r.risk_score, r.explanation AS risk_explanation,
                               COALESCE(w.active, false) AS whitelisted
                        FROM members m
                        LEFT JOIN risk_assessments r
                               ON r.member_id = m.id AND r.is_current = true
                        LEFT JOIN whitelist w
                               ON w.member_id = m.id AND w.active = true
                        WHERE m.monitored_chat_id = ?
                        """);
        List<Object> args = new ArrayList<>();
        args.add(filter.monitoredChatId());

        if (filter.status() != null && !filter.status().isBlank()) {
            String st = filter.status().trim().toUpperCase(Locale.ROOT);
            if ("ACTIVE".equals(st)) {
                sql.append(
                        " AND m.membership_status IN ('MEMBER', 'ADMIN', 'CREATOR', 'RESTRICTED')");
            } else {
                sql.append(" AND m.membership_status = ?");
                args.add(st);
            }
        }
        if (filter.riskLevel() != null && !filter.riskLevel().isBlank()) {
            String rl = filter.riskLevel().trim().toUpperCase(Locale.ROOT);
            if ("SUSPICIOUS".equals(rl)) {
                sql.append(" AND r.risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL')");
            } else {
                sql.append(" AND r.risk_level = ?");
                args.add(rl);
            }
        }
        if (Boolean.TRUE.equals(filter.whitelisted())) {
            sql.append(" AND COALESCE(w.active, false) = true");
        }
        if (filter.joinedWithinHours() != null && filter.joinedWithinHours() > 0) {
            sql.append(" AND m.joined_at >= ?");
            args.add(Timestamp.from(now.minus(Duration.ofHours(filter.joinedWithinHours()))));
        }
        if (filter.query() != null && !filter.query().isBlank()) {
            String raw = filter.query().trim();
            String like = "%" + raw.replace("@", "").toLowerCase(Locale.ROOT) + "%";
            sql.append(
                    """
                     AND (CAST(m.telegram_user_id AS text) LIKE ?
                          OR lower(COALESCE(m.current_username, '')) LIKE ?
                          OR lower(COALESCE(m.first_name, '') || ' ' || COALESCE(m.last_name, '')) LIKE ?
                          OR lower(COALESCE(m.bio, '')) LIKE ?)
                    """);
            args.add("%" + raw + "%");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (cursorKey != null) {
            sql.append(" AND (m.last_seen_at, m.id) < (?, ?)");
            args.add(Timestamp.from(cursorKey.lastSeenAt()));
            args.add(cursorKey.memberId());
        }
        sql.append(" ORDER BY m.last_seen_at DESC, m.id DESC LIMIT ?");
        args.add(limit + 1);

        List<ChatMemberSummary> rows =
                jdbcTemplate.query(sql.toString(), DIRECTORY_MAPPER, args.toArray());
        String nextCursor = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            ChatMemberSummary last = rows.getLast();
            nextCursor = encodeCursor(last.lastSeenAt(), last.memberId());
        }
        ChatMemberStats stats = computeChatMemberStats(filter.monitoredChatId(), now);
        return new ChatMemberPage(List.copyOf(rows), nextCursor, stats);
    }

    @Override
    public ChatMemberStats computeChatMemberStats(UUID monitoredChatId, Instant now) {
        if (monitoredChatId == null) {
            return new ChatMemberStats(0, 0, 0, 0, 0, 0, 0, 0);
        }
        Timestamp since24h = Timestamp.from(now.minus(Duration.ofHours(24)));
        return jdbcTemplate.queryForObject(
                """
                SELECT
                    count(*) AS total_members,
                    count(*) FILTER (WHERE m.membership_status IN ('MEMBER', 'ADMIN', 'CREATOR', 'RESTRICTED')) AS active_members,
                    count(*) FILTER (WHERE m.joined_at >= ?) AS joined_24h,
                    count(*) FILTER (WHERE m.membership_status = 'RESTRICTED') AS muted_members,
                    count(*) FILTER (WHERE m.membership_status = 'KICKED') AS banned_members,
                    count(*) FILTER (WHERE m.membership_status = 'LEFT') AS left_members,
                    (SELECT count(*)
                     FROM risk_assessments r
                     JOIN members rm ON rm.id = r.member_id
                     WHERE rm.monitored_chat_id = ?
                       AND r.is_current = true
                       AND r.risk_level IN ('MEDIUM', 'HIGH', 'CRITICAL')) AS suspicious_members,
                    (SELECT count(*)
                     FROM whitelist w
                     JOIN members wm ON wm.id = w.member_id
                     WHERE wm.monitored_chat_id = ?
                       AND w.active = true) AS whitelisted_members
                FROM members m
                WHERE m.monitored_chat_id = ?
                """,
                (rs, rowNum) ->
                        new ChatMemberStats(
                                rs.getLong("total_members"),
                                rs.getLong("active_members"),
                                rs.getLong("joined_24h"),
                                rs.getLong("muted_members"),
                                rs.getLong("banned_members"),
                                rs.getLong("left_members"),
                                rs.getLong("suspicious_members"),
                                rs.getLong("whitelisted_members")),
                since24h,
                monitoredChatId,
                monitoredChatId,
                monitoredChatId);
    }

    @Override
    public Optional<ChatMemberSummary> findChatMemberSummary(
            UUID monitoredChatId, long telegramUserId) {
        if (monitoredChatId == null) {
            return Optional.empty();
        }
        return jdbcTemplate
                .query(
                        """
                        SELECT m.id, m.monitored_chat_id, m.telegram_user_id, m.current_username,
                               m.first_name, m.last_name, m.bio, m.has_profile_photo,
                               m.membership_status, m.message_count, m.joined_at, m.last_seen_at,
                               m.muted_until,
                               r.risk_level, r.risk_score, r.explanation AS risk_explanation,
                               COALESCE(w.active, false) AS whitelisted
                        FROM members m
                        LEFT JOIN risk_assessments r
                               ON r.member_id = m.id AND r.is_current = true
                        LEFT JOIN whitelist w
                               ON w.member_id = m.id AND w.active = true
                        WHERE m.monitored_chat_id = ? AND m.telegram_user_id = ?
                        """,
                        DIRECTORY_MAPPER,
                        monitoredChatId,
                        telegramUserId)
                .stream()
                .findFirst();
    }

    @Override
    public UUID upsertGroupMessage(UpsertGroupMessageCommand cmd) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO group_messages (
                    id, monitored_chat_id, chat_id, message_id, member_id, telegram_user_id,
                    sender_chat_id, message_type, masked_text, sent_at, edited_at,
                    created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                ON CONFLICT (chat_id, message_id) DO UPDATE SET
                    monitored_chat_id = COALESCE(EXCLUDED.monitored_chat_id, group_messages.monitored_chat_id),
                    masked_text = COALESCE(EXCLUDED.masked_text, group_messages.masked_text),
                    edited_at = COALESCE(EXCLUDED.edited_at, group_messages.edited_at),
                    updated_at = EXCLUDED.updated_at,
                    version = group_messages.version + 1
                RETURNING id
                """,
                UUID.class,
                cmd.id(),
                cmd.monitoredChatId(),
                cmd.chatId(),
                cmd.messageId(),
                cmd.memberId(),
                cmd.telegramUserId(),
                cmd.senderChatId(),
                cmd.messageType(),
                cmd.maskedText(),
                Timestamp.from(cmd.sentAt()),
                cmd.editedAt() != null ? Timestamp.from(cmd.editedAt()) : null,
                Timestamp.from(cmd.now()),
                Timestamp.from(cmd.now()));
    }

    @Override
    public void updateClassification(
            UUID groupMessageId, String messageType, String maskedText, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE group_messages
                SET message_type = ?, masked_text = ?, updated_at = ?, version = version + 1
                WHERE id = ?
                """,
                messageType,
                maskedText,
                Timestamp.from(now),
                groupMessageId);
    }

    private static String encodeCursor(Instant lastSeenAt, UUID memberId) {
        long epoch = lastSeenAt != null ? lastSeenAt.toEpochMilli() : 0L;
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString((epoch + ":" + memberId).getBytes(StandardCharsets.UTF_8));
    }

    private static CursorKey decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split(":", 2);
            return new CursorKey(
                    Instant.ofEpochMilli(Long.parseLong(parts[0])), UUID.fromString(parts[1]));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private record CursorKey(Instant lastSeenAt, UUID memberId) {}
}
