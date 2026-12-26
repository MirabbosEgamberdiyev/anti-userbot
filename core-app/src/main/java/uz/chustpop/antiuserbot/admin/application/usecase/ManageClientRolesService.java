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

    /**
     * Assigns a role by {@code @username} when the user's numeric Telegram ID is not yet known. The
     * moment that user opens the bot (or starts {@code /start}), {@link
     * #claimPendingRolesIfMatched} binds their permanent numeric ID automatically.
     */
    @Transactional
    public ClientChatRole assignRoleByUsername(
            UUID monitoredChatId,
            String rawUsername,
            String displayName,
            ClientRoleType role,
            long grantedByTelegramId,
            String actorName,
            String actorRole,
            Instant expiresAt) {
        String username = cleanUsername(rawUsername);
        if (username == null || !username.matches("[A-Za-z][A-Za-z0-9_]{3,31}")) {
            throw new IllegalArgumentException(
                    "Invalid Telegram @username format (4-32 letters, digits, underscores)");
        }
        ClientChatRole saved =
                repository.upsertPendingByUsername(
                        UuidV7.generate(clock),
                        monitoredChatId,
                        username,
                        displayName,
                        role,
                        grantedByTelegramId,
                        expiresAt,
                        clock.instant());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("monitoredChatId", monitoredChatId.toString());
        details.put("roleId", saved.id().toString());
        details.put("role", saved.role().name());
        details.put("pendingUsername", username);
        auditUseCase.record(
                new AdminAction(
                        grantedByTelegramId,
                        actorName,
                        actorRole,
                        "CLIENT_ROLE_ASSIGNED_BY_USERNAME",
                        null,
                        details));
        return saved;
    }

    /**
     * Atomically binds any pending {@code @username} roles matching the incoming Telegram user's
     * handle to their permanent numeric {@code telegramUserId}.
     */
    @Transactional
    public List<ClientChatRole> claimPendingRolesIfMatched(
            long telegramUserId, String rawUsername, String displayName) {
        String username = cleanUsername(rawUsername);
        if (telegramUserId <= 0 || username == null) {
            return List.of();
        }
        Instant now = clock.instant();
        List<ClientChatRole> pending = repository.findPendingByUsername(username, now);
        if (pending.isEmpty()) {
            return List.of();
        }
        List<ClientChatRole> claimed = new java.util.ArrayList<>();
        for (ClientChatRole p : pending) {
            if (repository.claimPendingRole(p.id(), telegramUserId, displayName, now)) {
                ClientChatRole bound = repository.findById(p.id()).orElse(p);
                claimed.add(bound);
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("monitoredChatId", p.monitoredChatId().toString());
                details.put("roleId", p.id().toString());
                details.put("role", p.role().name());
                details.put("claimedUsername", username);
                auditUseCase.record(
                        new AdminAction(
                                telegramUserId,
                                "@" + username,
                                "SYSTEM",
                                "CLIENT_ROLE_CLAIMED",
                                telegramUserId,
                                details));
            }
        }
        return claimed;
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
