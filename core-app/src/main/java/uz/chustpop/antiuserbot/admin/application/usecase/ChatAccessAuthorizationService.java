package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.ClientChatRoleRepository;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;

/**
 * Enforces real-time multi-tenant chat authorization against PostgreSQL on every API and Bot
 * operation so revoked or expired clients are rejected immediately regardless of JWT lifetime.
 */
@Service
public class ChatAccessAuthorizationService {

    private final ClientChatRoleRepository roleRepository;
    private final MonitoredChatPort monitoredChatPort;
    private final DetectionSettingsProvider settingsProvider;
    private final Clock clock;

    public ChatAccessAuthorizationService(
            ClientChatRoleRepository roleRepository,
            MonitoredChatPort monitoredChatPort,
            DetectionSettingsProvider settingsProvider,
            Clock clock) {
        this.roleRepository = roleRepository;
        this.monitoredChatPort = monitoredChatPort;
        this.settingsProvider = settingsProvider;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public boolean isGlobalRole(String role) {
        return "OWNER".equalsIgnoreCase(role)
                || "ADMIN".equalsIgnoreCase(role)
                || "VIEWER".equalsIgnoreCase(role);
    }

    @Transactional(readOnly = true)
    public boolean isOwner(String role, Long telegramUserId) {
        if ("OWNER".equalsIgnoreCase(role)) {
            return true;
        }
        return telegramUserId != null
                && settingsProvider.configuredOwnerTelegramIds().contains(telegramUserId);
    }

    /**
     * Lists all monitored chats visible to the authenticated principal along with their effective
     * role for each chat.
     */
    @Transactional(readOnly = true)
    public List<AccessibleChat> listAccessibleChats(String jwtRole, Long telegramUserId) {
        if ("OWNER".equalsIgnoreCase(jwtRole)) {
            return monitoredChatPort.listAll().stream()
                    .map(c -> new AccessibleChat(c, "OWNER"))
                    .toList();
        }
        if ("ADMIN".equalsIgnoreCase(jwtRole) || "VIEWER".equalsIgnoreCase(jwtRole)) {
            String effective = "ADMIN".equalsIgnoreCase(jwtRole) ? "ADMIN" : "VIEWER";
            return monitoredChatPort.listByStatus(MonitoredChatStatus.ACTIVE).stream()
                    .map(c -> new AccessibleChat(c, effective))
                    .toList();
        }
        if (telegramUserId == null) {
            return List.of();
        }
        Instant now = clock.instant();
        List<ClientChatRole> activeRoles = roleRepository.findActiveByUser(telegramUserId, now);
        if (activeRoles.isEmpty()) {
            return List.of();
        }
        Map<UUID, ClientChatRole> byChatId =
                activeRoles.stream()
                        .collect(
                                Collectors.toMap(
                                        ClientChatRole::monitoredChatId, r -> r, (a, b) -> a));
        return monitoredChatPort.listByIds(List.copyOf(byChatId.keySet())).stream()
                .filter(MonitoredChat::isActive)
                .map(c -> new AccessibleChat(c, byChatId.get(c.id()).role().name()))
                .toList();
    }

    /**
     * Verifies real-time read access to {@code monitoredChatId} and returns the effective role.
     *
     * @throws AccessDeniedException when the principal cannot access this chat
     */
    @Transactional(readOnly = true)
    public AuthorizedChat requireReadAccess(
            UUID monitoredChatId, String jwtRole, Long telegramUserId) {
        if (monitoredChatId == null) {
            throw new AccessDeniedException("Monitored chat ID is required");
        }
        if ("OWNER".equalsIgnoreCase(jwtRole)) {
            MonitoredChat chat =
                    monitoredChatPort
                            .findById(monitoredChatId)
                            .orElseThrow(() -> new AccessDeniedException("Chat access denied"));
            return new AuthorizedChat(chat, "OWNER");
        }
        if ("ADMIN".equalsIgnoreCase(jwtRole) || "VIEWER".equalsIgnoreCase(jwtRole)) {
            MonitoredChat chat =
                    monitoredChatPort
                            .findById(monitoredChatId)
                            .filter(MonitoredChat::isActive)
                            .orElseThrow(() -> new AccessDeniedException("Chat access denied"));
            return new AuthorizedChat(chat, jwtRole.toUpperCase(java.util.Locale.ROOT));
        }
        ClientChatRole activeRole = requireActiveClientRole(monitoredChatId, telegramUserId);
        MonitoredChat chat =
                monitoredChatPort
                        .findById(monitoredChatId)
                        .filter(MonitoredChat::isActive)
                        .orElseThrow(() -> new AccessDeniedException("Chat access denied"));
        return new AuthorizedChat(chat, activeRole.role().name());
    }

    /**
     * Verifies real-time write/moderation access to {@code monitoredChatId} ({@code OWNER}, {@code
     * ADMIN}, or active {@code CLIENT_ADMIN}). {@code CLIENT_VIEWER} and {@code VIEWER} are always
     * rejected with {@link AccessDeniedException} (403).
     */
    @Transactional(readOnly = true)
    public AuthorizedChat requireWriteAccess(
            UUID monitoredChatId, String jwtRole, Long telegramUserId) {
        if ("VIEWER".equalsIgnoreCase(jwtRole) || "CLIENT_VIEWER".equalsIgnoreCase(jwtRole)) {
            throw new AccessDeniedException("Read-only role cannot perform write operations");
        }
        AuthorizedChat auth = requireReadAccess(monitoredChatId, jwtRole, telegramUserId);
        if ("CLIENT_VIEWER".equals(auth.effectiveRole()) || "VIEWER".equals(auth.effectiveRole())) {
            throw new AccessDeniedException("Read-only role cannot perform write operations");
        }
        return auth;
    }

    /** Resolves an optional client chat assignment in Telegram bot flows (private chat). */
    @Transactional(readOnly = true)
    public Optional<ClientChatRole> findEffectiveClientRole(
            UUID monitoredChatId, long telegramUserId) {
        Instant now = clock.instant();
        return roleRepository
                .findByChatAndUser(monitoredChatId, telegramUserId)
                .filter(r -> r.isEffectiveAt(now))
                .filter(
                        r ->
                                monitoredChatPort
                                        .findById(monitoredChatId)
                                        .map(MonitoredChat::isActive)
                                        .orElse(false));
    }

    @Transactional(readOnly = true)
    public List<ClientChatRole> findActiveClientRoles(long telegramUserId) {
        return roleRepository.findActiveByUser(telegramUserId, clock.instant());
    }

    private ClientChatRole requireActiveClientRole(UUID monitoredChatId, Long telegramUserId) {
        if (telegramUserId == null) {
            throw new AccessDeniedException("Client identity missing");
        }
        Instant now = clock.instant();
        return roleRepository
                .findByChatAndUser(monitoredChatId, telegramUserId)
                .filter(r -> r.isEffectiveAt(now))
                .orElseThrow(() -> new AccessDeniedException("Chat access revoked or not granted"));
    }

    public boolean canAssignClientRole(
            String actorRole,
            UUID monitoredChatId,
            Long actorTelegramId,
            ClientRoleType targetRole) {
        if ("OWNER".equalsIgnoreCase(actorRole)) {
            return true;
        }
        if (targetRole == ClientRoleType.CLIENT_VIEWER && actorTelegramId != null) {
            return findEffectiveClientRole(monitoredChatId, actorTelegramId)
                    .map(r -> r.role() == ClientRoleType.CLIENT_ADMIN)
                    .orElse(false);
        }
        return false;
    }

    public record AccessibleChat(MonitoredChat chat, String effectiveRole) {}

    public record AuthorizedChat(MonitoredChat chat, String effectiveRole) {}
}
