package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Negative;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AccessibleChat;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AuthorizedChat;
import uz.chustpop.antiuserbot.admin.application.usecase.ManageClientRolesService;
import uz.chustpop.antiuserbot.admin.application.usecase.MonitoredChatOnboardingService;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleNotFoundException;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberStats;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;

/** Multi-tenant monitored chats, OWNER approval queue, and client role assignment REST API. */
@RestController
@RequestMapping("/api/v1/chats")
public class AdminChatsController {

    private final ChatAccessAuthorizationService authorizationService;
    private final MonitoredChatPort monitoredChatPort;
    private final MonitoredChatOnboardingService onboardingService;
    private final ManageClientRolesService clientRolesService;
    private final MemberDirectoryQueryPort memberDirectoryPort;
    private final AdminAuthService authService;

    public AdminChatsController(
            ChatAccessAuthorizationService authorizationService,
            MonitoredChatPort monitoredChatPort,
            MonitoredChatOnboardingService onboardingService,
            ManageClientRolesService clientRolesService,
            MemberDirectoryQueryPort memberDirectoryPort,
            AdminAuthService authService) {
        this.authorizationService = authorizationService;
        this.monitoredChatPort = monitoredChatPort;
        this.onboardingService = onboardingService;
        this.clientRolesService = clientRolesService;
        this.memberDirectoryPort = memberDirectoryPort;
        this.authService = authService;
    }

    @GetMapping
    public List<ChatSummaryResponse> listChats(@AuthenticationPrincipal Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        List<AccessibleChat> accessible = authorizationService.listAccessibleChats(role, tgId);
        return accessible.stream()
                .map(
                        ac ->
                                toResponse(
                                        ac.chat(),
                                        ac.effectiveRole(),
                                        memberDirectoryPort.getMemberStats(ac.chat().id())))
                .toList();
    }

    @PostMapping
    public ResponseEntity<ChatSummaryResponse> createOrActivateChat(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateChatRequest request) {
        requireOwner(jwt);
        MonitoredChat saved =
                monitoredChatPort.ensureActiveChat(
                        request.telegramChatId(), request.chatType(), request.title());
        ChatMemberStats stats = memberDirectoryPort.getMemberStats(saved.id());
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + saved.version() + "\"")
                .body(toResponse(saved, "OWNER", stats));
    }

    @PatchMapping("/{chatId}")
    public ResponseEntity<ChatSummaryResponse> updateChat(
            @PathVariable UUID chatId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateChatRequest request) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        AuthorizedChat auth = authorizationService.requireWriteAccess(chatId, role, tgId);
        Optional<Long> expectedVersion = IfMatchParser.parse(ifMatch);

        MonitoredChat updated = auth.chat();
        if (request.status() != null && !request.status().isBlank()) {
            requireOwner(jwt);
            MonitoredChatStatus next =
                    MonitoredChatStatus.valueOf(request.status().trim().toUpperCase(Locale.ROOT));
            updated = monitoredChatPort.changeStatus(chatId, next, expectedVersion);
            expectedVersion = Optional.of(updated.version());
        }
        if (request.title() != null || request.alertChatId() != null) {
            String nextTitle = "OWNER".equals(auth.effectiveRole()) ? request.title() : null;
            updated =
                    monitoredChatPort.updateSettings(
                            chatId, nextTitle, request.alertChatId(), null, null, expectedVersion);
        }
        ChatMemberStats stats = memberDirectoryPort.getMemberStats(updated.id());
        return ResponseEntity.ok()
                .eTag("\"" + updated.version() + "\"")
                .body(toResponse(updated, auth.effectiveRole(), stats));
    }

    @PostMapping("/{chatId}/approve")
    public ResponseEntity<ChatSummaryResponse> approveChat(
            @PathVariable UUID chatId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody(required = false) ApproveChatRequest request) {
        requireOwner(jwt);
        Long ownerId = Optional.ofNullable(JwtPrincipalClaims.telegramUserId(jwt)).orElse(0L);
        String ownerName = JwtPrincipalClaims.actorName(jwt, "owner");
        ClientRoleType requesterRole = null;
        if (request != null
                && request.requesterRole() != null
                && !request.requesterRole().isBlank()) {
            requesterRole =
                    ClientRoleType.valueOf(request.requesterRole().trim().toUpperCase(Locale.ROOT));
        }
        Long alertChatId = request != null ? request.alertChatId() : null;
        MonitoredChat approved =
                onboardingService.approveChat(
                        chatId,
                        ownerId,
                        ownerName,
                        requesterRole,
                        alertChatId,
                        IfMatchParser.parse(ifMatch));
        return ResponseEntity.ok()
                .eTag("\"" + approved.version() + "\"")
                .body(
                        toResponse(
                                approved,
                                "OWNER",
                                memberDirectoryPort.getMemberStats(approved.id())));
    }

    @PostMapping("/{chatId}/reject")
    public ResponseEntity<ChatSummaryResponse> rejectChat(
            @PathVariable UUID chatId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt) {
        requireOwner(jwt);
        Long ownerId = Optional.ofNullable(JwtPrincipalClaims.telegramUserId(jwt)).orElse(0L);
        String ownerName = JwtPrincipalClaims.actorName(jwt, "owner");
        MonitoredChat rejected =
                onboardingService.rejectChat(
                        chatId, ownerId, ownerName, IfMatchParser.parse(ifMatch));
        return ResponseEntity.ok()
                .eTag("\"" + rejected.version() + "\"")
                .body(
                        toResponse(
                                rejected,
                                "OWNER",
                                memberDirectoryPort.getMemberStats(rejected.id())));
    }

    @GetMapping("/{chatId}/clients")
    public List<ClientRoleResponse> listClients(
            @PathVariable UUID chatId, @AuthenticationPrincipal Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        authorizationService.requireWriteAccess(chatId, role, tgId);
        return clientRolesService.listByChat(chatId).stream()
                .map(AdminChatsController::toClientRoleResponse)
                .toList();
    }

    @PostMapping("/{chatId}/clients")
    public ResponseEntity<ClientRoleResponse> assignClient(
            @PathVariable UUID chatId,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AssignClientRoleRequest request) {
        String actorRole = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long actorId = JwtPrincipalClaims.telegramUserId(jwt);
        ClientRoleType targetRole =
                ClientRoleType.valueOf(request.role().trim().toUpperCase(Locale.ROOT));
        if (!authorizationService.canAssignClientRole(actorRole, chatId, actorId, targetRole)) {
            throw new AccessDeniedException(
                    "Only OWNER can assign CLIENT_ADMIN; CLIENT_ADMIN may assign CLIENT_VIEWER only");
        }
        ClientChatRole saved;
        if (request.telegramUserId() != null && request.telegramUserId() > 0) {
            saved =
                    clientRolesService.assignRole(
                            chatId,
                            request.telegramUserId(),
                            request.telegramUsername(),
                            request.displayName(),
                            targetRole,
                            actorId != null ? actorId : 0L,
                            JwtPrincipalClaims.actorName(jwt, actorRole),
                            actorRole,
                            request.expiresAt());
        } else if (request.telegramUsername() != null && !request.telegramUsername().isBlank()) {
            saved =
                    clientRolesService.assignRoleByUsername(
                            chatId,
                            request.telegramUsername(),
                            request.displayName(),
                            targetRole,
                            actorId != null ? actorId : 0L,
                            JwtPrincipalClaims.actorName(jwt, actorRole),
                            actorRole,
                            request.expiresAt());
        } else {
            throw new IllegalArgumentException(
                    "Either telegramUserId or telegramUsername is required");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + saved.version() + "\"")
                .body(toClientRoleResponse(saved));
    }

    @PatchMapping("/{chatId}/clients/{roleId}")
    public ResponseEntity<ClientRoleResponse> updateClient(
            @PathVariable UUID chatId,
            @PathVariable UUID roleId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody UpdateClientRoleRequest request) {
        String actorRole = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long actorId = JwtPrincipalClaims.telegramUserId(jwt);
        ClientRoleType nextRole =
                request.role() != null && !request.role().isBlank()
                        ? ClientRoleType.valueOf(request.role().trim().toUpperCase(Locale.ROOT))
                        : null;
        ClientRoleStatus nextStatus =
                request.status() != null && !request.status().isBlank()
                        ? ClientRoleStatus.valueOf(request.status().trim().toUpperCase(Locale.ROOT))
                        : null;
        if (!"OWNER".equals(actorRole)) {
            ClientChatRole existing =
                    clientRolesService
                            .findById(roleId)
                            .filter(r -> r.monitoredChatId().equals(chatId))
                            .orElseThrow(() -> new ClientRoleNotFoundException(roleId));
            if (existing.role() != ClientRoleType.CLIENT_VIEWER
                    || (nextRole != null && nextRole != ClientRoleType.CLIENT_VIEWER)
                    || !authorizationService.canAssignClientRole(
                            actorRole, chatId, actorId, ClientRoleType.CLIENT_VIEWER)) {
                throw new AccessDeniedException("Only OWNER can modify CLIENT_ADMIN roles");
            }
        }
        ClientChatRole updated =
                clientRolesService.updateRole(
                        chatId,
                        roleId,
                        nextRole,
                        nextStatus,
                        request.expiresAt(),
                        IfMatchParser.parse(ifMatch),
                        actorId,
                        JwtPrincipalClaims.actorName(jwt, actorRole),
                        actorRole);
        return ResponseEntity.ok()
                .eTag("\"" + updated.version() + "\"")
                .body(toClientRoleResponse(updated));
    }

    @DeleteMapping("/{chatId}/clients/{roleId}")
    public ResponseEntity<ClientRoleResponse> revokeClient(
            @PathVariable UUID chatId,
            @PathVariable UUID roleId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt) {
        String actorRole = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long actorId = JwtPrincipalClaims.telegramUserId(jwt);
        if (!"OWNER".equals(actorRole)) {
            ClientChatRole existing =
                    clientRolesService
                            .findById(roleId)
                            .filter(r -> r.monitoredChatId().equals(chatId))
                            .orElseThrow(() -> new ClientRoleNotFoundException(roleId));
            if (existing.role() != ClientRoleType.CLIENT_VIEWER
                    || !authorizationService.canAssignClientRole(
                            actorRole, chatId, actorId, ClientRoleType.CLIENT_VIEWER)) {
                throw new AccessDeniedException("Only OWNER can revoke CLIENT_ADMIN roles");
            }
        }
        ClientChatRole revoked =
                clientRolesService.revokeRole(
                        chatId,
                        roleId,
                        IfMatchParser.parse(ifMatch),
                        actorId,
                        JwtPrincipalClaims.actorName(jwt, actorRole),
                        actorRole);
        return ResponseEntity.ok()
                .eTag("\"" + revoked.version() + "\"")
                .body(toClientRoleResponse(revoked));
    }

    @PostMapping("/{chatId}/clients/{roleId}/login-code")
    public ResponseEntity<IssuedLoginCodeResponse> issueClientLoginCode(
            @PathVariable UUID chatId,
            @PathVariable UUID roleId,
            @AuthenticationPrincipal Jwt jwt) {
        requireOwner(jwt);
        ClientChatRole role =
                clientRolesService
                        .findById(roleId)
                        .filter(r -> r.monitoredChatId().equals(chatId))
                        .orElseThrow(() -> new ClientRoleNotFoundException(roleId));
        if (role.status() != ClientRoleStatus.ACTIVE) {
            throw new IllegalArgumentException("Cannot issue login code for revoked client");
        }
        if (role.isPendingClaim()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        IssuedCode issued = authService.issueOneTimeCode(role.telegramUserId(), role.role().name());
        return ResponseEntity.ok(
                new IssuedLoginCodeResponse(
                        issued.code(), issued.role(), role.telegramUserId(), issued.expiresAt()));
    }

    private void requireOwner(Jwt jwt) {
        if (!"OWNER".equals(JwtPrincipalClaims.highestRole(jwt, "VIEWER"))) {
            throw new AccessDeniedException("OWNER role required");
        }
    }

    private static ChatSummaryResponse toResponse(
            MonitoredChat chat, String effectiveRole, ChatMemberStats stats) {
        return new ChatSummaryResponse(
                chat.id(),
                chat.telegramChatId(),
                chat.chatType(),
                chat.title(),
                chat.username(),
                chat.status().name(),
                effectiveRole,
                chat.requestedByTelegramId(),
                chat.requestedByUsername(),
                chat.requestedByName(),
                chat.approvedAt(),
                chat.alertChatId(),
                chat.botIsAdmin(),
                chat.botCanBan(),
                stats,
                chat.version());
    }

    private static ClientRoleResponse toClientRoleResponse(ClientChatRole r) {
        return new ClientRoleResponse(
                r.id(),
                r.monitoredChatId(),
                r.telegramUserId(),
                r.telegramUsername(),
                r.displayName(),
                r.role().name(),
                r.status().name(),
                r.grantedByTelegramId(),
                r.expiresAt(),
                r.createdAt(),
                r.updatedAt(),
                r.version());
    }

    public record CreateChatRequest(
            @NotNull @Negative Long telegramChatId,
            @NotBlank @Size(max = 32) String chatType,
            @NotBlank @Size(max = 200) String title) {}

    public record UpdateChatRequest(
            @Size(max = 200) String title, @Size(max = 32) String status, Long alertChatId) {}

    public record ApproveChatRequest(@Size(max = 32) String requesterRole, Long alertChatId) {}

    public record AssignClientRoleRequest(
            Long telegramUserId,
            @Size(max = 64) String telegramUsername,
            @Size(max = 128) String displayName,
            @NotBlank @Size(max = 32) String role,
            Instant expiresAt) {}

    public record UpdateClientRoleRequest(
            @Size(max = 32) String role, @Size(max = 32) String status, Instant expiresAt) {}

    public record IssuedLoginCodeResponse(
            String code, String role, long telegramUserId, Instant expiresAt) {}

    public record ChatSummaryResponse(
            UUID id,
            long telegramChatId,
            String chatType,
            String title,
            String username,
            String status,
            String effectiveRole,
            Long requestedByTelegramId,
            String requestedByUsername,
            String requestedByName,
            Instant approvedAt,
            Long alertChatId,
            boolean botIsAdmin,
            boolean botCanBan,
            ChatMemberStats memberStats,
            long version) {}

    public record ClientRoleResponse(
            UUID id,
            UUID monitoredChatId,
            Long telegramUserId,
            String telegramUsername,
            String displayName,
            String role,
            String status,
            long grantedByTelegramId,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt,
            long version) {}
}
