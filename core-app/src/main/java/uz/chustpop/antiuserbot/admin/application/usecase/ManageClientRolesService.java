package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.ClientChatRoleRepository;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleNotFoundException;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/** Manages tenant-scoped client role assignments ({@code CLIENT_ADMIN} / {@code CLIENT_VIEWER}). */
@Service
public class ManageClientRolesService {

    private final ClientChatRoleRepository repository;
    private final RecordAdminActionUseCase auditUseCase;
    private final Clock clock;

    public ManageClientRolesService(
            ClientChatRoleRepository repository,
            RecordAdminActionUseCase auditUseCase,
            Clock clock) {
        this.repository = repository;
        this.auditUseCase = auditUseCase;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ClientChatRole> listByChat(UUID monitoredChatId) {
        return repository.findByChat(monitoredChatId);
    }

    @Transactional(readOnly = true)
    public Optional<ClientChatRole> findById(UUID roleId) {
        return repository.findById(roleId);
    }

    @Transactional
    public ClientChatRole assignRole(
            UUID monitoredChatId,
            long telegramUserId,
            String telegramUsername,
            String displayName,
            ClientRoleType role,
            long grantedByTelegramId,
            String actorName,
            String actorRole,
            Instant expiresAt) {
        if (telegramUserId <= 0) {
            throw new IllegalArgumentException("Telegram user ID must be positive");
        }
        ClientChatRole saved =
                repository.upsert(
                        UuidV7.generate(clock),
                        monitoredChatId,
                        telegramUserId,
                        cleanUsername(telegramUsername),
                        displayName,
                        role,
                        grantedByTelegramId,
                        expiresAt,
                        clock.instant());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("monitoredChatId", monitoredChatId.toString());
        details.put("roleId", saved.id().toString());
        details.put("role", saved.role().name());
        if (expiresAt != null) {
            details.put("expiresAt", expiresAt.toString());
        }
        auditUseCase.record(
                new AdminAction(
                        grantedByTelegramId,
                        actorName,
                        actorRole,
                        "CLIENT_ROLE_ASSIGNED",
                        telegramUserId,
                        details));
        return saved;
    }

    @Transactional
    public ClientChatRole updateRole(
            UUID monitoredChatId,
            UUID roleId,
            ClientRoleType role,
            ClientRoleStatus status,
            Instant expiresAt,
            Optional<Long> expectedVersion,
            Long actorTelegramId,
            String actorName,
            String actorRole) {
        ClientChatRole existing =
                repository
                        .findById(roleId)
                        .filter(r -> r.monitoredChatId().equals(monitoredChatId))
                        .orElseThrow(() -> new ClientRoleNotFoundException(roleId));
        ClientChatRole updated =
                repository.updateRoleOrStatus(
                        existing.id(), role, status, expiresAt, expectedVersion, clock.instant());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("monitoredChatId", monitoredChatId.toString());
        details.put("roleId", updated.id().toString());
        details.put("role", updated.role().name());
        details.put("status", updated.status().name());
        auditUseCase.record(
                new AdminAction(
                        actorTelegramId,
                        actorName,
                        actorRole,
                        updated.status() == ClientRoleStatus.REVOKED
                                ? "CLIENT_ROLE_REVOKED"
                                : "CLIENT_ROLE_UPDATED",
                        updated.telegramUserId(),
                        details));
        return updated;
    }

    @Transactional
    public ClientChatRole revokeRole(
            UUID monitoredChatId,
            UUID roleId,
            Optional<Long> expectedVersion,
            Long actorTelegramId,
            String actorName,
            String actorRole) {
        return updateRole(
                monitoredChatId,
                roleId,
                null,
                ClientRoleStatus.REVOKED,
                null,
                expectedVersion,
                actorTelegramId,
                actorName,
                actorRole);
    }

    private static String cleanUsername(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.startsWith("@") ? trimmed.substring(1) : trimmed;
    }
}
