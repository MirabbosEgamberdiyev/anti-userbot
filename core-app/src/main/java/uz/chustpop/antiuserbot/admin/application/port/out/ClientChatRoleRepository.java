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

    ClientChatRole updateRoleOrStatus(
            UUID id,
            ClientRoleType role,
            ClientRoleStatus status,
            Instant expiresAt,
            Optional<Long> expectedVersion,
            Instant now);
}
