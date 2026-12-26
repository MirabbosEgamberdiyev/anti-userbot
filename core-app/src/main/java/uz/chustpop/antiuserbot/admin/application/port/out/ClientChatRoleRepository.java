package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;

public interface ClientChatRoleRepository {

    Optional<ClientChatRole> findById(UUID id);

    Optional<ClientChatRole> findByChatAndUser(UUID monitoredChatId, long telegramUserId);

    Optional<ClientChatRole> findByChatAndPendingUsername(
            UUID monitoredChatId, String telegramUsername);

    List<ClientChatRole> findPendingByUsername(String telegramUsername, Instant now);

    List<ClientChatRole> findByChat(UUID monitoredChatId);

    List<ClientChatRole> findActiveByUser(long telegramUserId, Instant now);

    ClientChatRole upsert(
            UUID id,
            UUID monitoredChatId,
            long telegramUserId,
            String telegramUsername,
            String displayName,
            ClientRoleType role,
            long grantedByTelegramId,
            Instant expiresAt,
            Instant now);

    ClientChatRole upsertPendingByUsername(
            UUID id,
            UUID monitoredChatId,
            String telegramUsername,
            String displayName,
            ClientRoleType role,
            long grantedByTelegramId,
            Instant expiresAt,
            Instant now);

    boolean claimPendingRole(UUID roleId, long telegramUserId, String displayName, Instant now);

    ClientChatRole updateRoleOrStatus(
            UUID id,
            ClientRoleType role,
            ClientRoleStatus status,
            Instant expiresAt,
            Optional<Long> expectedVersion,
            Instant now);
}
