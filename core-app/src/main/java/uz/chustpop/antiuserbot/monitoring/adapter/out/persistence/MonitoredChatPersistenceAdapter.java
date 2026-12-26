package uz.chustpop.antiuserbot.monitoring.adapter.out.persistence;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberNoteRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoredChatRepository;
import uz.chustpop.antiuserbot.monitoring.domain.MemberNote;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatNotFoundException;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.shared.domain.OptimisticConcurrencyException;

@Repository
public class MonitoredChatPersistenceAdapter
        implements MonitoredChatRepository, MemberNoteRepository {

    private static final RowMapper<MonitoredChat> CHAT_MAPPER =
            (rs, rowNum) -> {
                Timestamp approvedTs = rs.getTimestamp("approved_at");
                Timestamp rejectedTs = rs.getTimestamp("rejected_until");
                return new MonitoredChat(
                        rs.getObject("id", UUID.class),
                        rs.getLong("telegram_chat_id"),
                        rs.getString("chat_type"),
                        rs.getString("title"),
                        rs.getString("username"),
                        MonitoredChatStatus.valueOf(rs.getString("status")),
                        rs.getObject("requested_by_telegram_id", Long.class),
                        rs.getString("requested_by_username"),
                        rs.getString("requested_by_name"),
                        rs.getObject("approved_by_telegram_id", Long.class),
                        approvedTs != null ? approvedTs.toInstant() : null,
                        rejectedTs != null ? rejectedTs.toInstant() : null,
                        rs.getObject("alert_chat_id", Long.class),
                        rs.getBoolean("bot_is_admin"),
                        rs.getBoolean("bot_can_ban"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getLong("version"));
            };

    private static final RowMapper<MemberNote> NOTE_MAPPER =
            (rs, rowNum) ->
                    new MemberNote(
                            rs.getObject("id", UUID.class),
                            rs.getObject("monitored_chat_id", UUID.class),
                            rs.getObject("member_id", UUID.class),
                            rs.getObject("author_telegram_id", Long.class),
                            rs.getString("author_display_name"),
                            rs.getString("note_text"),
                            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public MonitoredChatPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<MonitoredChat> findById(UUID id) {
        return jdbcTemplate
                .query("SELECT * FROM monitored_chats WHERE id = ?", CHAT_MAPPER, id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<MonitoredChat> findByTelegramChatId(long telegramChatId) {
        return jdbcTemplate
                .query(
                        "SELECT * FROM monitored_chats WHERE telegram_chat_id = ?",
                        CHAT_MAPPER,
                        telegramChatId)
                .stream()
                .findFirst();
    }

    @Override
    public List<MonitoredChat> findAll() {
        return jdbcTemplate.query(
                "SELECT * FROM monitored_chats ORDER BY created_at DESC", CHAT_MAPPER);
    }

    @Override
    public List<MonitoredChat> findByStatus(MonitoredChatStatus status) {
        return jdbcTemplate.query(
                "SELECT * FROM monitored_chats WHERE status = ? ORDER BY updated_at DESC",
                CHAT_MAPPER,
                status.name());
    }

    @Override
    public List<MonitoredChat> findByIds(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT * FROM monitored_chats WHERE id = ANY (?) ORDER BY created_at DESC",
                CHAT_MAPPER,
                (Object) ids.toArray(UUID[]::new));
    }

    @Override
    public List<MonitoredChat> findStalePendingBefore(Instant cutoff) {
        return jdbcTemplate.query(
                """
                SELECT * FROM monitored_chats
                WHERE status = 'PENDING_APPROVAL' AND created_at < ?
                ORDER BY created_at ASC
                """,
                CHAT_MAPPER,
                Timestamp.from(cutoff));
    }

    @Override
    public MonitoredChat upsert(UpsertMonitoredChatCommand cmd) {
        Timestamp nowTs = Timestamp.from(cmd.now());
        jdbcTemplate.update(
                """
                INSERT INTO monitored_chats (
                    id, telegram_chat_id, chat_type, title, username, status,
                    requested_by_telegram_id, requested_by_username, requested_by_name,
                    approved_by_telegram_id, approved_at, rejected_until, alert_chat_id,
                    bot_is_admin, bot_can_ban, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                ON CONFLICT (telegram_chat_id) DO UPDATE SET
                    chat_type = EXCLUDED.chat_type,
                    title = EXCLUDED.title,
                    username = COALESCE(EXCLUDED.username, monitored_chats.username),
                    status = EXCLUDED.status,
                    requested_by_telegram_id = COALESCE(
                        EXCLUDED.requested_by_telegram_id, monitored_chats.requested_by_telegram_id),
                    requested_by_username = COALESCE(
                        EXCLUDED.requested_by_username, monitored_chats.requested_by_username),
                    requested_by_name = COALESCE(
                        EXCLUDED.requested_by_name, monitored_chats.requested_by_name),
                    approved_by_telegram_id = COALESCE(
                        EXCLUDED.approved_by_telegram_id, monitored_chats.approved_by_telegram_id),
                    approved_at = COALESCE(EXCLUDED.approved_at, monitored_chats.approved_at),
                    rejected_until = EXCLUDED.rejected_until,
                    alert_chat_id = COALESCE(EXCLUDED.alert_chat_id, monitored_chats.alert_chat_id),
                    bot_is_admin = EXCLUDED.bot_is_admin,
                    bot_can_ban = EXCLUDED.bot_can_ban,
                    updated_at = EXCLUDED.updated_at,
                    version = monitored_chats.version + 1
                """,
                ps -> {
                    ps.setObject(1, cmd.id());
                    ps.setLong(2, cmd.telegramChatId());
                    ps.setString(3, cmd.chatType());
                    ps.setString(4, cmd.title());
                    ps.setString(5, cmd.username());
                    ps.setString(6, cmd.status().name());
                    setNullableLong(ps, 7, cmd.requestedByTelegramId());
                    ps.setString(8, cmd.requestedByUsername());
                    ps.setString(9, cmd.requestedByName());
                    setNullableLong(ps, 10, cmd.approvedByTelegramId());
                    ps.setTimestamp(
                            11, cmd.approvedAt() != null ? Timestamp.from(cmd.approvedAt()) : null);
                    ps.setTimestamp(
                            12,
                            cmd.rejectedUntil() != null
                                    ? Timestamp.from(cmd.rejectedUntil())
                                    : null);
                    setNullableLong(ps, 13, cmd.alertChatId());
                    ps.setBoolean(14, cmd.botIsAdmin());
                    ps.setBoolean(15, cmd.botCanBan());
                    ps.setTimestamp(16, nowTs);
                    ps.setTimestamp(17, nowTs);
                });
        return findByTelegramChatId(cmd.telegramChatId())
                .orElseThrow(() -> new IllegalStateException("MonitoredChat missing after upsert"));
    }

    @Override
    public MonitoredChat updateStatus(
            UUID id,
            MonitoredChatStatus newStatus,
            Long approvedByTelegramId,
            Instant approvedAt,
            Instant rejectedUntil,
            Long alertChatId,
            Optional<Long> expectedVersion,
            Instant now) {
        StringBuilder sql =
                new StringBuilder(
                        """
                        UPDATE monitored_chats
                        SET status = ?,
                            approved_by_telegram_id = COALESCE(?, approved_by_telegram_id),
                            approved_at = COALESCE(?, approved_at),
                            rejected_until = ?,
                            alert_chat_id = COALESCE(?, alert_chat_id),
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ?
                        """);
        List<Object> args = new ArrayList<>();
        args.add(newStatus.name());
        args.add(approvedByTelegramId);
        args.add(approvedAt != null ? Timestamp.from(approvedAt) : null);
        args.add(rejectedUntil != null ? Timestamp.from(rejectedUntil) : null);
        args.add(alertChatId);
        args.add(Timestamp.from(now));
        args.add(id);
        if (expectedVersion.isPresent()) {
            sql.append(" AND version = ?");
            args.add(expectedVersion.get());
        }
        int rows = jdbcTemplate.update(sql.toString(), args.toArray());
        if (rows == 0) {
            if (findById(id).isEmpty()) {
                throw new MonitoredChatNotFoundException(id);
            }
            throw new OptimisticConcurrencyException("MonitoredChat version mismatch: " + id);
        }
        return findById(id).orElseThrow(() -> new MonitoredChatNotFoundException(id));
    }

    @Override
    public MonitoredChat updateMetadata(
            UUID id,
            String title,
            String username,
            Long alertChatId,
            Boolean botIsAdmin,
            Boolean botCanBan,
            Optional<Long> expectedVersion,
            Instant now) {
        StringBuilder sql =
                new StringBuilder(
                        """
                        UPDATE monitored_chats
                        SET title = COALESCE(?, title),
                            username = COALESCE(?, username),
                            alert_chat_id = COALESCE(?, alert_chat_id),
                            bot_is_admin = COALESCE(?, bot_is_admin),
                            bot_can_ban = COALESCE(?, bot_can_ban),
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ?
                        """);
        List<Object> args = new ArrayList<>();
        args.add(title);
        args.add(username);
        args.add(alertChatId);
        args.add(botIsAdmin);
        args.add(botCanBan);
        args.add(Timestamp.from(now));
        args.add(id);
        if (expectedVersion.isPresent()) {
            sql.append(" AND version = ?");
            args.add(expectedVersion.get());
        }
        int rows = jdbcTemplate.update(sql.toString(), args.toArray());
        if (rows == 0) {
            if (findById(id).isEmpty()) {
                throw new MonitoredChatNotFoundException(id);
            }
            throw new OptimisticConcurrencyException("MonitoredChat version mismatch: " + id);
        }
        return findById(id).orElseThrow(() -> new MonitoredChatNotFoundException(id));
    }

    @Override
    public MemberNote insert(
            UUID id,
            UUID monitoredChatId,
            UUID memberId,
            Long authorTelegramId,
            String authorDisplayName,
            String noteText,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                INSERT INTO member_notes (
                    id, monitored_chat_id, member_id, author_telegram_id,
                    author_display_name, note_text, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                ps -> {
                    ps.setObject(1, id);
                    ps.setObject(2, monitoredChatId);
                    ps.setObject(3, memberId);
                    setNullableLong(ps, 4, authorTelegramId);
                    ps.setString(5, authorDisplayName);
                    ps.setString(6, noteText);
                    ps.setTimestamp(7, ts);
                });
        return new MemberNote(
                id, monitoredChatId, memberId, authorTelegramId, authorDisplayName, noteText, now);
    }

    @Override
    public List<MemberNote> findByChatAndMember(UUID monitoredChatId, UUID memberId, int limit) {
        return jdbcTemplate.query(
                """
                SELECT * FROM member_notes
                WHERE monitored_chat_id = ? AND member_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """,
                NOTE_MAPPER,
                monitoredChatId,
                memberId,
                Math.max(1, Math.min(limit, 100)));
    }

    private static void setNullableLong(java.sql.PreparedStatement ps, int index, Long value)
            throws java.sql.SQLException {
        if (value != null) {
            ps.setLong(index, value);
        } else {
            ps.setNull(index, Types.BIGINT);
        }
    }
}
