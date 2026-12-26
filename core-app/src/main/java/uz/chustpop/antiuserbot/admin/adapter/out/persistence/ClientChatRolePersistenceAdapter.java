package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.ClientChatRoleRepository;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleNotFoundException;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.shared.domain.OptimisticConcurrencyException;

@Repository
public class ClientChatRolePersistenceAdapter implements ClientChatRoleRepository {

    private static final RowMapper<ClientChatRole> ROLE_MAPPER =
            (rs, rowNum) -> {
                Timestamp expTs = rs.getTimestamp("expires_at");
                return new ClientChatRole(
                        rs.getObject("id", UUID.class),
                        rs.getObject("monitored_chat_id", UUID.class),
                        rs.getObject("telegram_user_id", Long.class),
                        rs.getString("telegram_username"),
                        rs.getString("display_name"),
                        ClientRoleType.valueOf(rs.getString("role")),
                        ClientRoleStatus.valueOf(rs.getString("status")),
                        rs.getLong("granted_by_telegram_id"),
                        expTs != null ? expTs.toInstant() : null,
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getLong("version"));
            };

    private final JdbcTemplate jdbcTemplate;

    public ClientChatRolePersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<ClientChatRole> findById(UUID id) {
        return jdbcTemplate
                .query("SELECT * FROM client_chat_roles WHERE id = ?", ROLE_MAPPER, id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ClientChatRole> findByChatAndUser(UUID monitoredChatId, long telegramUserId) {
        return jdbcTemplate
                .query(
                        "SELECT * FROM client_chat_roles WHERE monitored_chat_id = ? AND telegram_user_id = ?",
                        ROLE_MAPPER,
                        monitoredChatId,
                        telegramUserId)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<ClientChatRole> findByChatAndPendingUsername(
            UUID monitoredChatId, String telegramUsername) {
        if (telegramUsername == null || telegramUsername.isBlank()) {
            return Optional.empty();
        }
        return jdbcTemplate
                .query(
                        """
                        SELECT * FROM client_chat_roles
                        WHERE monitored_chat_id = ?
                          AND telegram_user_id IS NULL
                          AND lower(telegram_username) = lower(?)
                        """,
                        ROLE_MAPPER,
                        monitoredChatId,
                        telegramUsername.trim())
                .stream()
                .findFirst();
    }

    @Override
    public List<ClientChatRole> findPendingByUsername(String telegramUsername, Instant now) {
        if (telegramUsername == null || telegramUsername.isBlank()) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT r.* FROM client_chat_roles r
                JOIN monitored_chats c ON c.id = r.monitored_chat_id
                WHERE r.telegram_user_id IS NULL
                  AND lower(r.telegram_username) = lower(?)
                  AND r.status = 'ACTIVE'
                  AND (r.expires_at IS NULL OR r.expires_at > ?)
                  AND c.status IN ('ACTIVE', 'WAITING_ADMIN')
                ORDER BY r.created_at DESC
                """,
                ROLE_MAPPER,
                telegramUsername.trim(),
                Timestamp.from(now));
    }

    @Override
    public List<ClientChatRole> findByChat(UUID monitoredChatId) {
        return jdbcTemplate.query(
                "SELECT * FROM client_chat_roles WHERE monitored_chat_id = ? ORDER BY created_at DESC",
                ROLE_MAPPER,
                monitoredChatId);
    }

    @Override
    public List<ClientChatRole> findActiveByUser(long telegramUserId, Instant now) {
        return jdbcTemplate.query(
                """
                SELECT r.* FROM client_chat_roles r
                JOIN monitored_chats c ON c.id = r.monitored_chat_id
                WHERE r.telegram_user_id = ?
                  AND r.status = 'ACTIVE'
                  AND (r.expires_at IS NULL OR r.expires_at > ?)
                  AND c.status = 'ACTIVE'
                ORDER BY r.created_at DESC
                """,
                ROLE_MAPPER,
                telegramUserId,
                Timestamp.from(now));
    }

    @Override
    public ClientChatRole upsert(
            UUID id,
            UUID monitoredChatId,
            long telegramUserId,
            String telegramUsername,
            String displayName,
            ClientRoleType role,
            long grantedByTelegramId,
            Instant expiresAt,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        Timestamp expTs = expiresAt != null ? Timestamp.from(expiresAt) : null;
        jdbcTemplate.update(
                """
                INSERT INTO client_chat_roles (
                    id, monitored_chat_id, telegram_user_id, telegram_username,
                    display_name, role, status, granted_by_telegram_id,
                    expires_at, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, 0)
                ON CONFLICT (monitored_chat_id, telegram_user_id) WHERE telegram_user_id IS NOT NULL DO UPDATE SET
                    telegram_username = COALESCE(
                        EXCLUDED.telegram_username, client_chat_roles.telegram_username),
                    display_name = COALESCE(
                        EXCLUDED.display_name, client_chat_roles.display_name),
                    role = EXCLUDED.role,
                    status = 'ACTIVE',
                    granted_by_telegram_id = EXCLUDED.granted_by_telegram_id,
                    expires_at = EXCLUDED.expires_at,
                    updated_at = EXCLUDED.updated_at,
                    version = client_chat_roles.version + 1
                """,
                id,
                monitoredChatId,
                telegramUserId,
                telegramUsername,
                displayName,
                role.name(),
                grantedByTelegramId,
                expTs,
                ts,
                ts);
        return findByChatAndUser(monitoredChatId, telegramUserId)
                .orElseThrow(
                        () -> new IllegalStateException("ClientChatRole missing after upsert"));
    }

    @Override
    public ClientChatRole upsertPendingByUsername(
            UUID id,
            UUID monitoredChatId,
            String telegramUsername,
            String displayName,
            ClientRoleType role,
            long grantedByTelegramId,
            Instant expiresAt,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        Timestamp expTs = expiresAt != null ? Timestamp.from(expiresAt) : null;
        jdbcTemplate.update(
                """
                INSERT INTO client_chat_roles (
                    id, monitored_chat_id, telegram_user_id, telegram_username,
                    display_name, role, status, granted_by_telegram_id,
                    expires_at, created_at, updated_at, version
                ) VALUES (?, ?, NULL, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, 0)
                ON CONFLICT (monitored_chat_id, lower(telegram_username))
                    WHERE telegram_username IS NOT NULL AND telegram_user_id IS NULL
                DO UPDATE SET
                    display_name = COALESCE(
                        EXCLUDED.display_name, client_chat_roles.display_name),
                    role = EXCLUDED.role,
                    status = 'ACTIVE',
                    granted_by_telegram_id = EXCLUDED.granted_by_telegram_id,
                    expires_at = EXCLUDED.expires_at,
                    updated_at = EXCLUDED.updated_at,
                    version = client_chat_roles.version + 1
                """,
                id,
                monitoredChatId,
                telegramUsername,
                displayName,
                role.name(),
                grantedByTelegramId,
                expTs,
                ts,
                ts);
        return findByChatAndPendingUsername(monitoredChatId, telegramUsername)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Pending ClientChatRole missing after upsert"));
    }

    @Override
    public boolean claimPendingRole(
            UUID roleId, long telegramUserId, String displayName, Instant now) {
        int rows =
                jdbcTemplate.update(
                        """
                        UPDATE client_chat_roles
                        SET telegram_user_id = ?,
                            display_name = COALESCE(?, display_name),
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ? AND telegram_user_id IS NULL AND status = 'ACTIVE'
                        """,
                        telegramUserId,
                        displayName,
                        Timestamp.from(now),
                        roleId);
        return rows > 0;
    }

    @Override
    public ClientChatRole updateRoleOrStatus(
            UUID id,
            ClientRoleType role,
            ClientRoleStatus status,
            Instant expiresAt,
            Optional<Long> expectedVersion,
            Instant now) {
        StringBuilder sql =
                new StringBuilder(
                        """
                        UPDATE client_chat_roles
                        SET role = COALESCE(?, role),
                            status = COALESCE(?, status),
                            expires_at = ?,
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ?
                        """);
        List<Object> args = new ArrayList<>();
        args.add(role != null ? role.name() : null);
        args.add(status != null ? status.name() : null);
        args.add(expiresAt != null ? Timestamp.from(expiresAt) : null);
        args.add(Timestamp.from(now));
        args.add(id);
        if (expectedVersion.isPresent()) {
            sql.append(" AND version = ?");
            args.add(expectedVersion.get());
        }
        int rows = jdbcTemplate.update(sql.toString(), args.toArray());
        if (rows == 0) {
            if (findById(id).isEmpty()) {
                throw new ClientRoleNotFoundException(id);
            }
            throw new OptimisticConcurrencyException("ClientChatRole version mismatch: " + id);
        }
        return findById(id).orElseThrow(() -> new ClientRoleNotFoundException(id));
    }
}
