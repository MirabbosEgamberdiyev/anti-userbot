package uz.chustpop.antiuserbot.monitoring.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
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
                return new MemberProfile(
                        rs.getObject("id", UUID.class),
                        rs.getLong("telegram_user_id"),
                        rs.getString("current_username"),
                        rs.getString("first_name"),
                        rs.getString("last_name"),
                        rs.getString("bio"),
                        rs.getObject("has_profile_photo", Boolean.class),
                        joinedTs != null ? joinedTs.toInstant() : null,
                        MembershipStatus.valueOf(rs.getString("membership_status")),
                        rs.getTimestamp("first_seen_at").toInstant(),
                        rs.getTimestamp("last_seen_at").toInstant());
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
        Optional<MemberProfile> existingBefore = findByTelegramUserId(cmd.telegramUserId());
        UUID candidateId =
                existingBefore.map(MemberProfile::id).orElseGet(() -> UuidV7.generate(clock));
        Instant now = clock.instant();
        Timestamp seenTs = Timestamp.from(cmd.seenAt());
        Timestamp joinedTs = cmd.joinedAt() != null ? Timestamp.from(cmd.joinedAt()) : null;

        MembershipStatus initialStatus =
                cmd.statusIfKnown() != null ? cmd.statusIfKnown() : MembershipStatus.UNKNOWN;

        jdbcTemplate.update(
                """
                INSERT INTO members (
                    id, telegram_user_id, current_username, first_name, last_name,
                    bio, has_profile_photo, joined_at, membership_status,
                    first_seen_at, last_seen_at, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                ON CONFLICT (telegram_user_id) DO UPDATE SET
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
                    last_seen_at = GREATEST(members.last_seen_at, EXCLUDED.last_seen_at),
                    updated_at = EXCLUDED.updated_at,
                    version = members.version + 1
                """,
                candidateId,
                cmd.telegramUserId(),
                cmd.username(),
                cmd.firstName(),
                cmd.lastName(),
                cmd.bio(),
                cmd.hasProfilePhoto(),
                joinedTs,
                initialStatus.name(),
                seenTs,
                seenTs,
                Timestamp.from(now),
                Timestamp.from(now),
                cmd.profileAuthoritative(),
                cmd.profileAuthoritative(),
                cmd.profileAuthoritative(),
                cmd.statusInferred());

        MemberProfile current =
                findByTelegramUserId(cmd.telegramUserId())
                        .orElseThrow(
                                () -> new IllegalStateException("Member missing after upsert"));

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
                // The user removed the username: close the open history interval.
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
                        "SELECT * FROM members WHERE telegram_user_id = ?",
                        MEMBER_MAPPER,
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
    public UUID upsertGroupMessage(UpsertGroupMessageCommand cmd) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO group_messages (
                    id, chat_id, message_id, member_id, telegram_user_id, sender_chat_id,
                    message_type, masked_text, sent_at, edited_at, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                ON CONFLICT (chat_id, message_id) DO UPDATE SET
                    masked_text = COALESCE(EXCLUDED.masked_text, group_messages.masked_text),
                    edited_at = COALESCE(EXCLUDED.edited_at, group_messages.edited_at),
                    updated_at = EXCLUDED.updated_at,
                    version = group_messages.version + 1
                RETURNING id
                """,
                UUID.class,
                cmd.id(),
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
}
