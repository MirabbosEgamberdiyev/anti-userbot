package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AccessibleChat;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;
import uz.chustpop.antiuserbot.shared.domain.TdlibConnectionState;

/** Read-only operational snapshot for the Web Admin UI header and status strip. */
@RestController
@RequestMapping("/api/v1/system")
public class AdminSystemOverviewController {

    private final MonitoredGroupProvider monitoredGroupProvider;
    private final MonitoredChatPort monitoredChatPort;
    private final ChatAccessAuthorizationService authorizationService;
    private final MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase;
    private final ManageExternalSourcesUseCase externalSourcesUseCase;
    private final AdminNotificationPort notificationPort;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public AdminSystemOverviewController(
            MonitoredGroupProvider monitoredGroupProvider,
            MonitoredChatPort monitoredChatPort,
            ChatAccessAuthorizationService authorizationService,
            MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            AdminNotificationPort notificationPort,
            AntiUserbotProperties properties,
            Clock clock) {
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.monitoredChatPort = monitoredChatPort;
        this.authorizationService = authorizationService;
        this.workerHeartbeatUseCase = workerHeartbeatUseCase;
        this.externalSourcesUseCase = externalSourcesUseCase;
        this.notificationPort = notificationPort;
        this.properties = properties;
        this.clock = clock;
    }

    @GetMapping("/overview")
    public SystemOverviewResponse overview(
            @RequestParam(required = false) UUID chatId, @AuthenticationPrincipal Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        MonitoredGroupSummary group;
        int activeSources;

        if (chatId != null) {
            MonitoredChat chat = authorizationService.requireReadAccess(chatId, role, tgId).chat();
            group =
                    new MonitoredGroupSummary(
                            chat.isActive(),
                            chat.telegramChatId(),
                            chat.title(),
                            chat.chatType(),
                            chat.approvedAt());
            activeSources =
                    (int)
                            externalSourcesUseCase.listForChat(chat.id()).stream()
                                    .filter(s -> "ACTIVE".equals(s.status()))
                                    .count();
        } else if (!authorizationService.isGlobalRole(role)) {
            List<AccessibleChat> accessible = authorizationService.listAccessibleChats(role, tgId);
            if (accessible.isEmpty()) {
                throw new AccessDeniedException("No active chat access");
            }
            MonitoredChat chat = accessible.getFirst().chat();
            group =
                    new MonitoredGroupSummary(
                            chat.isActive(),
                            chat.telegramChatId(),
                            chat.title(),
                            chat.chatType(),
                            chat.approvedAt());
            activeSources =
                    (int)
                            externalSourcesUseCase.listForChat(chat.id()).stream()
                                    .filter(s -> "ACTIVE".equals(s.status()))
                                    .count();
        } else {
            group =
                    monitoredGroupProvider
                            .linkedGroup()
                            .map(AdminSystemOverviewController::toGroupSummary)
                            .orElse(new MonitoredGroupSummary(false, null, null, null, null));
            activeSources = externalSourcesUseCase.listActive().size();
        }

        boolean workerConfigured =
                properties.ops().monitorWorkerBaseUrl() != null
                        && !properties.ops().monitorWorkerBaseUrl().isBlank();
        boolean workerHealthy = workerHeartbeatUseCase.isWorkerHealthy();
        WorkerSummary worker =
                workerHeartbeatUseCase
                        .latestStatus()
                        .map(s -> toWorkerSummary(s, workerConfigured, workerHealthy))
                        .orElseGet(
                                () -> {
                                    TdlibConnectionState state =
                                            TdlibConnectionState.resolve(
                                                    workerConfigured, false, false, null, null);
                                    return new WorkerSummary(
                                            false, null, state.name(), null, null, null, 0);
                                });

        OutboxSnapshot outbox = notificationPort.outboxSnapshot();
        String mode = properties.telegram().pollingEnabled() ? "POLLING" : "WEBHOOK";
        int pendingApprovals =
                "OWNER".equals(role)
                        ? monitoredChatPort
                                .listByStatus(MonitoredChatStatus.PENDING_APPROVAL)
                                .size()
                        : 0;

        return new SystemOverviewResponse(
                mode,
                group,
                worker,
                activeSources,
                new OutboxSummary(
                        outbox.pending(),
                        outbox.processing(),
                        outbox.failedLast24h(),
                        outbox.oldestPendingSeconds()),
                pendingApprovals,
                clock.instant());
    }

    private static MonitoredGroupSummary toGroupSummary(LinkedGroup g) {
        return new MonitoredGroupSummary(true, g.chatId(), g.title(), g.source(), g.since());
    }

    private static WorkerSummary toWorkerSummary(
            WorkerStatusView status, boolean workerConfigured, boolean healthy) {
        TdlibConnectionState canonical =
                TdlibConnectionState.resolve(
                        workerConfigured, true, healthy, status.status(), status.authState());
        return new WorkerSummary(
                healthy,
                status.workerId(),
                canonical.name(),
                status.authState(),
                status.detail(),
                status.lastHeartbeatAt(),
                status.activeSourcesCount());
    }

    public record SystemOverviewResponse(
            String mode,
            MonitoredGroupSummary monitoredGroup,
            WorkerSummary worker,
            int activeSourcesCount,
            OutboxSummary outbox,
            int pendingApprovalsCount,
            Instant serverTime) {}

    public record MonitoredGroupSummary(
            boolean linked, Long chatId, String title, String source, Instant since) {}

    public record WorkerSummary(
            boolean healthy,
            String workerId,
            String status,
            String authState,
            String detail,
            Instant lastHeartbeatAt,
            int activeSourcesCount) {}

    public record OutboxSummary(
            long pending, long processing, long failedLast24h, long oldestPendingSeconds) {}
}
