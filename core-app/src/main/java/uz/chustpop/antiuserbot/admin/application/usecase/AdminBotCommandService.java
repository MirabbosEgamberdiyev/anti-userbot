package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminBotMenuService.PreviewRole;
import uz.chustpop.antiuserbot.admin.domain.BotTextCatalog;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.AdminCallback;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;
import uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter;

/**
 * Routes authorized Telegram admin bot slash commands, group-link prompts, and signed admin
 * callbacks, delegating rich card menus to {@link AdminBotMenuService} and imperative operations to
 * {@link AdminBotOperationsCommandService}.
 */
@Service
public class AdminBotCommandService {

    private static final Logger log = LoggerFactory.getLogger(AdminBotCommandService.class);

    /** Ids of supergroups and channels are below this, those of basic groups above. */
    private static final long SUPERGROUP_ID_LIMIT = -1_000_000_000_000L;

    /** Telegram's stand-in for an admin who acts anonymously: it may be one of ours. */
    private static final long ANONYMOUS_ADMIN_ID = 1_087_968_824L;

    private static final Set<String> AUDITED_COMMANDS =
            Set.of(
                    "/add_source",
                    "/pause_source",
                    "/resume_source",
                    "/web_login",
                    "/tdlib_code",
                    "/tdlib_password");

    private final AdminNotificationPort notificationPort;
    private final ManageExternalSourcesUseCase externalSourcesUseCase;
    private final DetectionQueryPort detectionQueryPort;
    private final MonitoredGroupControlService groupControl;
    private final AdminBotMenuService menuService;
    private final AdminBotOperationsCommandService operationsService;
    private final MonitoredChatOnboardingService onboardingService;
    private final ClientBotMenuService clientMenuService;
    private final ManageClientRolesService clientRolesService;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final DetectionSettingsProvider settingsProvider;
    private final AdminAuthService authService;
    private final CallbackTokenService callbackTokens;
    private final AntiUserbotProperties properties;
    private final UpdateDeduplicationPort updateDeduplicationPort;
    private final RecordAdminActionUseCase auditUseCase;
    private final Clock clock;
    private final SlidingWindowRateLimiter rejectionPerActor;
    private final SlidingWindowRateLimiter rejectionGlobal;

    public AdminBotCommandService(
            AdminNotificationPort notificationPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            DetectionQueryPort detectionQueryPort,
            MonitoredGroupControlService groupControl,
            AdminBotMenuService menuService,
            AdminBotOperationsCommandService operationsService,
            MonitoredChatOnboardingService onboardingService,
            ClientBotMenuService clientMenuService,
            ManageClientRolesService clientRolesService,
            MonitoredGroupProvider monitoredGroupProvider,
            DetectionSettingsProvider settingsProvider,
            AdminAuthService authService,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            UpdateDeduplicationPort updateDeduplicationPort,
            RecordAdminActionUseCase auditUseCase,
            Clock clock) {
        this.notificationPort = notificationPort;
        this.externalSourcesUseCase = externalSourcesUseCase;
        this.detectionQueryPort = detectionQueryPort;
        this.groupControl = groupControl;
        this.menuService = menuService;
        this.operationsService = operationsService;
        this.onboardingService = onboardingService;
        this.clientMenuService = clientMenuService;
        this.clientRolesService = clientRolesService;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.settingsProvider = settingsProvider;
        this.authService = authService;
        this.callbackTokens = callbackTokens;
        this.properties = properties;
        this.updateDeduplicationPort = updateDeduplicationPort;
        this.auditUseCase = auditUseCase;
        this.clock = clock;
        this.rejectionPerActor = new SlidingWindowRateLimiter(1, Duration.ofMinutes(30), clock);
        this.rejectionGlobal = new SlidingWindowRateLimiter(30, Duration.ofHours(1), clock);
    }

    /**
     * Runs an admin slash command. Not transactional on purpose: each use case commits on its own,
     * so a failing command can still report the error to the admin.
     */
    public void handleCommand(AdminChatCommandEvent event) {
        if (event == null) {
            return;
        }
        boolean inAdminChat = Objects.equals(event.chatId(), properties.telegram().adminChatId());
        boolean configuredAdmin =
                settingsProvider.configuredAdminTelegramIds().contains(event.actorTelegramUserId());
        String trimmed = event.text() != null ? event.text().trim() : "";
        boolean isSlash = trimmed.startsWith("/");

        if (!isSlash) {
            if (inAdminChat && configuredAdmin) {
                try {
                    long actorId = event.actorTelegramUserId();
                    PreviewRole preview = menuService.previewRole(actorId);
                    if (menuService.isRealOwner(actorId)
                            && (preview == PreviewRole.CLIENT_ADMIN
                                    || preview == PreviewRole.CLIENT_VIEWER)
                            && clientMenuService != null
                            && clientMenuService.hasPendingPrompt(actorId)) {
                        clientMenuService.handlePendingInputPreview(
                                event,
                                preview == PreviewRole.CLIENT_ADMIN
                                        ? ClientRoleType.CLIENT_ADMIN
                                        : ClientRoleType.CLIENT_VIEWER,
                                menuService.roleSwitchButton(actorId));
                        return;
                    }
                    menuService.handlePendingInput(event);
                } catch (RuntimeException ex) {
                    log.warn("Admin prompt input failed: {}", LogSanitizer.describe(ex));
                    notificationPort.sendToAdminChat(
                            "Kiritish bajarilmadi: ichki xato. Qayta urinib ko'ring.");
                }
            } else if (event.chatId() == event.actorTelegramUserId()
                    && clientMenuService != null
                    && clientMenuService.hasActiveAccess(event.actorTelegramUserId())) {
                try {
                    clientMenuService.handlePendingInput(event);
                } catch (RuntimeException ex) {
                    log.warn("Client prompt input failed: {}", LogSanitizer.describe(ex));
                    notificationPort.sendToChat(
                            event.chatId(), "Kiritish bajarilmadi. Qayta urinib ko'ring.");
                }
            }
            return;
        }

        String[] parts = trimmed.split("\\s+", 4);
        String command = normalizeCommand(parts[0]);
        if (!inAdminChat || !configuredAdmin) {
            if (!configuredAdmin
                    && event.chatId() == event.actorTelegramUserId()
                    && clientRolesService != null
                    && event.actorUsername() != null) {
                var claimed =
                        clientRolesService.claimPendingRolesIfMatched(
                                event.actorTelegramUserId(), event.actorUsername(), null);
                if (!claimed.isEmpty()) {
                    notificationPort.sendToAdminChat(
                            "✅ Kutilayotgan mijoz (@"
                                    + event.actorUsername()
                                    + ") botga kirdi va bog'landi — Telegram ID: "
                                    + event.actorTelegramUserId());
                }
            }
            if (!configuredAdmin
                    && event.chatId() == event.actorTelegramUserId()
                    && clientMenuService != null
                    && clientMenuService.hasActiveAccess(event.actorTelegramUserId())) {
                handleClientSlashCommand(command, event);
                return;
            }
            rejectCommand(event, command, configuredAdmin);
            return;
        }
        menuService.cancelPrompt(event.chatId(), event.actorTelegramUserId());
        if (clientMenuService != null) {
            clientMenuService.cancelPrompt(event.actorTelegramUserId());
        }
        try {
            boolean shouldAuditOk = dispatchCommand(command, parts, event);
            if (shouldAuditOk) {
                auditCommand(command, parts, event, "OK");
            }
        } catch (RuntimeException ex) {
            auditCommand(command, parts, event, "FAILED");
            log.warn("Admin command {} failed: {}", command, LogSanitizer.describe(ex));
            notificationPort.sendToAdminChat(
                    "Buyruq bajarilmadi ("
                            + command
                            + "): ichki xato. Qayta urinib ko'ring yoki loglarni tekshiring.");
        }
    }

    private boolean dispatchCommand(String command, String[] parts, AdminChatCommandEvent event) {
        switch (command) {
            case "/start", "/menu", "/cancel" -> sendHomeForActor(event.actorTelegramUserId());
            case "/status" -> menuService.sendStatusCard(event.actorTelegramUserId());
            case "/help" -> menuService.sendHelpCard();
            case "/group" -> menuService.sendGroupCard();
            case "/set_group" ->
                    groupControl.requestGroup(
                            parts, event.actorTelegramUserId(), event.actorUsername());
            case "/unlink_group" -> groupControl.requestUnlink();
            case "/sources" -> menuService.sendSourcesCard();
            case "/add_source" -> operationsService.addSource(parts);
            case "/pause_source" -> operationsService.updateSourceStatus(parts, "PAUSED");
            case "/resume_source" -> operationsService.updateSourceStatus(parts, "ACTIVE");
            case "/whitelist" -> menuService.sendWhitelistCard();
            case "/whitelist_add" -> operationsService.addWhitelist(parts, event);
            case "/whitelist_remove" -> operationsService.removeWhitelist(parts, event);
            case "/suspects" -> menuService.sendSuspectsCard();
            case "/stats" -> menuService.sendStatsCard();
            case "/digest" -> menuService.sendDigestCard();
            case "/tdlib", "/tdlib_status" -> menuService.sendTdlibCard();
            case "/tdlib_code" -> operationsService.submitTdlibCode(parts, event);
            case "/tdlib_password" -> operationsService.submitTdlibPassword(parts, event);
            case "/web_login" -> {
                return issueWebLoginCode(parts, event);
            }
            default ->
                    notificationPort.sendToAdminChat(
                            "Noma'lum buyruq: " + command + "\nYordam uchun: /help");
        }
        return true;
    }

    public void handleBotMembershipUpdate(BotMembershipUpdatedEvent event) {
        if (event == null || event.chatId() == 0L) {
            return;
        }
        boolean isSupportedChat =
                "group".equalsIgnoreCase(event.chatType())
                        || "supergroup".equalsIgnoreCase(event.chatType())
                        || "channel".equalsIgnoreCase(event.chatType());
        if (!isSupportedChat) {
            return;
        }
        String status = event.newStatus();
        String title =
                event.chatTitle() != null ? event.chatTitle() : String.valueOf(event.chatId());
        boolean monitored = monitoredGroupProvider.isMonitored(event.chatId());
        boolean addedByAdmin =
                event.actorTelegramUserId() != null
                        && settingsProvider
                                .configuredAdminTelegramIds()
                                .contains(event.actorTelegramUserId());
        boolean nowAdmin =
                "administrator".equalsIgnoreCase(status) || "creator".equalsIgnoreCase(status);
        boolean nowPlainMember =
                "member".equalsIgnoreCase(status) || "restricted".equalsIgnoreCase(status);
        boolean wasAdmin =
                "administrator".equalsIgnoreCase(event.oldStatus())
                        || "creator".equalsIgnoreCase(event.oldStatus());

        // Auto-activate pre-registered WAITING_ADMIN chats even when promoted by a configured
        // admin.
        if (addedByAdmin && onboardingService != null && !monitored) {
            if (onboardingService.tryHandleWaitingAdminForAdmin(event)) {
                return;
            }
        }

        if (nowPlainMember) {
            if (monitored) {
                notificationPort.sendWarningToAdminChat(
                        "OGOHLANTIRISH: Bot kuzatilayotgan chatda ("
                                + title
                                + ") admin emas"
                                + (wasAdmin ? " (admin huquqi olib tashlandi)" : "")
                                + ". A'zolar kirib-chiqishi (chat_member) kelmaydi va BAN/UNBAN"
                                + " ishlamaydi. Botni \"Ban users\" huquqi bilan Admin qiling.");
            } else if (addedByAdmin) {
                notificationPort.sendToAdminChat(
                        "Bot chatga oddiy a'zo sifatida qo'shildi: "
                                + title
                                + " (chat ID "
                                + event.chatId()
                                + "). Kuzatuvni boshlash uchun botni \"Ban users\" huquqi bilan"
                                + " Admin qiling.");
            }
            return;
        }
        if (nowAdmin) {
            if (monitored) {
                return;
            }
            if (!addedByAdmin) {
                log.info(
                        "Ignoring bot promotion in chatId={} by non-admin telegramUserId={}",
                        event.chatId(),
                        event.actorTelegramUserId());
                return;
            }
            groupControl.offerLink(event.chatId(), title);
        } else if (("left".equalsIgnoreCase(status) || "kicked".equalsIgnoreCase(status))
                && monitoredGroupProvider.isMonitored(event.chatId())) {
            notificationPort.sendWarningToAdminChat(
                    "OGOHLANTIRISH: Bot kuzatilayotgan chatdan chiqarildi ("
                            + title
                            + ", chatId="
                            + event.chatId()
                            + ", holat="
                            + status
                            + ").");
        }
    }

    public void handleAdminCallback(TelegramCallbackReceivedEvent event) {
        if (event == null
                || event.callbackData() == null
                || !event.callbackData().startsWith("2")) {
            return;
        }
        if (!updateDeduplicationPort.markUpdateIfNew(
                event.updateId(), "ADMIN_CALLBACK", clock.instant())) {
            return;
        }
        Optional<AdminCallback> verifiedOpt =
                callbackTokens.verifyAdminCallback(event.callbackData());
        if (verifiedOpt.isEmpty()) {
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Noto'g'ri tugma imzosi", true);
            return;
        }
        AdminCallback cb = verifiedOpt.get();
        if (cb.action() == AdminBotMenuService.LANG_SWITCH) {
            long userId = event.fromTelegramUserId();
            boolean allowedChat =
                    event.chatId() == userId
                            || (event.chatId() == properties.telegram().adminChatId()
                                    && settingsProvider
                                            .configuredAdminTelegramIds()
                                            .contains(userId));
            if (!allowedChat) {
                notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                return;
            }
            handleLanguageSwitchCallback(event, cb.payload());
            return;
        }
        if (cb.action() == AdminBotMenuService.ROLE_SWITCH) {
            long userId = event.fromTelegramUserId();
            boolean allowedChat =
                    event.chatId() == properties.telegram().adminChatId()
                            || event.chatId() == userId;
            if (!allowedChat || !menuService.isRealOwner(userId)) {
                notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                return;
            }
            handleRoleSwitchCallback(event, cb.payload());
            return;
        }
        if (cb.action() == AdminBotMenuService.PUBLIC_INFO
                && (event.chatId() == event.fromTelegramUserId()
                        || (event.chatId() == properties.telegram().adminChatId()
                                && menuService.isRealOwner(event.fromTelegramUserId())))) {
            menuService.handlePublicCallback(event, cb);
            return;
        }
        if (cb.action() == ClientBotMenuService.CLIENT_HUB
                && clientMenuService != null
                && (event.chatId() == event.fromTelegramUserId()
                        || (event.chatId() == properties.telegram().adminChatId()
                                && menuService.isRealOwner(event.fromTelegramUserId())))) {
            long userId = event.fromTelegramUserId();
            if (menuService.isRealOwner(userId)) {
                PreviewRole preview = menuService.previewRole(userId);
                if (preview == PreviewRole.CLIENT_ADMIN || preview == PreviewRole.CLIENT_VIEWER) {
                    ClientRoleType clientRole =
                            preview == PreviewRole.CLIENT_ADMIN
                                    ? ClientRoleType.CLIENT_ADMIN
                                    : ClientRoleType.CLIENT_VIEWER;
                    clientMenuService.handleClientCallbackPreview(
                            event, cb.payload(), clientRole, menuService.roleSwitchButton(userId));
                    return;
                }
            }
            if (event.chatId() == event.fromTelegramUserId()) {
                clientMenuService.handleClientCallback(event, cb.payload());
                return;
            }
        }
        if (event.chatId() != properties.telegram().adminChatId()
                || !settingsProvider
                        .configuredAdminTelegramIds()
                        .contains(event.fromTelegramUserId())) {
            notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
            return;
        }
        switch (cb.action()) {
            case MonitoredGroupControlService.LINK -> groupControl.link(event, cb.payload());
            case MonitoredGroupControlService.UNLINK -> groupControl.unlink(event, cb.payload());
            case MonitoredChatOnboardingService.APPROVE_ACTION -> {
                if (onboardingService != null) {
                    onboardingService.handleApprovalCallback(event, cb.payload());
                }
            }
            case MonitoredGroupControlService.CANCEL -> {
                notificationPort.answerCallback(event.callbackQueryId(), "Bekor qilindi", false);
                menuService.renderHomeIntoMessage(event);
            }
            default -> {
                if (!menuService.handleMenuCallback(event, cb)) {
                    log.warn("Unknown admin callback action {} was ignored", (int) cb.action());
                }
            }
        }
    }

    /**
     * Anyone can add a bot to a group. One that a stranger has just added it to is left, so that
     * only admins decide where the bot is.
     */
    public void leaveIfAddedByAStranger(BotMembershipUpdatedEvent event) {
        boolean justAdded =
                "left".equalsIgnoreCase(event.oldStatus())
                        || "kicked".equalsIgnoreCase(event.oldStatus());
        boolean isIn =
                !"left".equalsIgnoreCase(event.newStatus())
                        && !"kicked".equalsIgnoreCase(event.newStatus());
        Long actor = event.actorTelegramUserId();
        if (!justAdded
                || !isIn
                || "private".equalsIgnoreCase(event.chatType())
                || actor == null
                || actor == ANONYMOUS_ADMIN_ID
                || settingsProvider.configuredAdminTelegramIds().contains(actor)
                || event.chatId() == properties.telegram().adminChatId()
                || monitoredGroupProvider.isMonitored(event.chatId())
                || watchesABasicGroup()) {
            return;
        }
        groupControl.leaveForeignGroup(event.chatId());
    }

    private boolean watchesABasicGroup() {
        long watched = monitoredGroupProvider.monitoredGroupId();
        return watched < 0L && watched > SUPERGROUP_ID_LIMIT;
    }

    private void sendHomeForActor(long actorId) {
        if (menuService.isRealOwner(actorId)) {
            PreviewRole preview = menuService.previewRole(actorId);
            switch (preview) {
                case PUBLIC -> menuService.sendPublicWelcome(actorId);
                case CLIENT_ADMIN, CLIENT_VIEWER -> {
                    ClientRoleType clientRole =
                            preview == PreviewRole.CLIENT_ADMIN
                                    ? ClientRoleType.CLIENT_ADMIN
                                    : ClientRoleType.CLIENT_VIEWER;
                    if (clientMenuService != null) {
                        clientMenuService.sendClientHubPreview(
                                actorId, clientRole, menuService.roleSwitchButton(actorId));
                    } else {
                        menuService.sendAdminHub(actorId);
                    }
                }
                case OWNER, ADMIN -> menuService.sendAdminHub(actorId);
            }
            return;
        }
        menuService.sendAdminHub(actorId);
    }

    private void handleLanguageSwitchCallback(TelegramCallbackReceivedEvent event, String payload) {
        long userId = event.fromTelegramUserId();
        String cmd = payload != null ? payload : "menu";
        if ("menu".equals(cmd)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            menuService.renderLanguageMenuIntoMessage(event);
            return;
        }
        if (cmd.startsWith("set:")) {
            BotLanguage chosen = BotLanguage.fromCode(cmd.substring(4));
            menuService.saveLanguage(userId, chosen);
            notificationPort.answerCallback(
                    event.callbackQueryId(), BotTextCatalog.t("lang.saved", chosen), false);
            renderHomeForActorIntoMessage(event);
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderHomeForActorIntoMessage(event);
    }

    private void renderHomeForActorIntoMessage(TelegramCallbackReceivedEvent event) {
        long userId = event.fromTelegramUserId();
        boolean inAdminChat = Objects.equals(event.chatId(), properties.telegram().adminChatId());
        boolean configuredAdmin = settingsProvider.configuredAdminTelegramIds().contains(userId);
        if (inAdminChat && configuredAdmin) {
            if (menuService.isRealOwner(userId)) {
                renderPreviewHome(event, menuService.previewRole(userId));
            } else {
                menuService.renderHomeIntoMessage(event);
            }
            return;
        }
        if (clientMenuService != null && clientMenuService.hasActiveAccess(userId)) {
            clientMenuService.renderClientHubIntoMessage(event);
            return;
        }
        menuService.renderPublicWelcomeIntoMessage(event);
    }

    private void handleRoleSwitchCallback(TelegramCallbackReceivedEvent event, String payload) {
        long userId = event.fromTelegramUserId();
        String cmd = payload != null ? payload : "menu";
        if ("menu".equals(cmd)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            menuService.renderRoleSwitcherIntoMessage(event);
            return;
        }
        if (cmd.startsWith("set:")) {
            Optional<PreviewRole> parsed = AdminBotMenuService.parsePreviewRole(cmd.substring(4));
            if (parsed.isEmpty()) {
                notificationPort.answerCallback(event.callbackQueryId(), "Noma'lum rol", true);
                return;
            }
            PreviewRole target = parsed.get();
            menuService.setPreviewRole(userId, target);
            menuService.cancelPrompt(event.chatId(), userId);
            if (clientMenuService != null) {
                clientMenuService.cancelPrompt(userId);
            }
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Rol: " + target.shortLabel, false);
            renderPreviewHome(event, target);
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderPreviewHome(event, menuService.previewRole(userId));
    }

    private void renderPreviewHome(TelegramCallbackReceivedEvent event, PreviewRole target) {
        long userId = event.fromTelegramUserId();
        switch (target) {
            case PUBLIC -> menuService.renderPublicWelcomeIntoMessage(event);
            case CLIENT_ADMIN, CLIENT_VIEWER -> {
                ClientRoleType clientRole =
                        target == PreviewRole.CLIENT_ADMIN
                                ? ClientRoleType.CLIENT_ADMIN
                                : ClientRoleType.CLIENT_VIEWER;
                if (clientMenuService != null) {
                    clientMenuService.renderClientHubPreview(
                            event, clientRole, menuService.roleSwitchButton(userId));
                } else {
                    menuService.renderHomeIntoMessage(event);
                }
            }
            case OWNER, ADMIN -> menuService.renderHomeIntoMessage(event);
        }
    }

    private void auditCommand(
            String command, String[] parts, AdminChatCommandEvent event, String outcome) {
        if (!AUDITED_COMMANDS.contains(command)) {
            return;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("command", command);
        details.put("outcome", outcome);
        if (parts.length > 1 && (command.endsWith("_source") || "/web_login".equals(command))) {
            String argument = LogSanitizer.sanitize(parts[1]);
            details.put("argument", argument.length() > 64 ? argument.substring(0, 64) : argument);
        }
        recordAudit(event, "BOT_COMMAND", details);
    }

    private void recordAudit(
            AdminChatCommandEvent event, String action, Map<String, Object> details) {
        try {
            auditUseCase.record(
                    new AdminAction(
                            event.actorTelegramUserId(),
                            event.actorUsername(),
                            "ADMIN",
                            action,
                            null,
                            details));
        } catch (RuntimeException ex) {
            log.error(
                    "Could not write audit entry for admin action {}: {}",
                    action,
                    LogSanitizer.describe(ex));
        }
    }

    private void handleClientSlashCommand(String command, AdminChatCommandEvent event) {
        long userId = event.actorTelegramUserId();
        clientMenuService.cancelPrompt(userId);
        switch (command) {
            case "/start", "/menu", "/cancel" -> clientMenuService.sendClientHub(userId);
            case "/web_login" -> clientMenuService.sendClientWebLoginCode(userId);
            default -> clientMenuService.sendClientHub(userId);
        }
    }

    private void rejectCommand(AdminChatCommandEvent event, String command, boolean admin) {
        log.warn(
                "Rejected admin command {} from telegramUserId={} in chatId={} (configuredAdmin={})",
                command,
                event.actorTelegramUserId(),
                event.chatId(),
                admin);
        if (!rejectionPerActor.tryAcquire(String.valueOf(event.actorTelegramUserId()))
                || !rejectionGlobal.tryAcquire("*")) {
            return;
        }
        if (!admin
                && event.chatId() == event.actorTelegramUserId()
                && ("/start".equals(command) || "/help".equals(command))) {
            menuService.sendPublicWelcome(event.chatId());
            return;
        }
        String text =
                admin
                        ? "Admin buyruqlari faqat admin chatida ishlaydi (chat ID "
                                + properties.telegram().adminChatId()
                                + "). Buyruqni o'sha chatda yuboring."
                        : "Bu bot faqat guruh ma'murlari uchun. Sizda bu buyruqni bajarish"
                                + " huquqi yo'q.";
        notificationPort.sendToChat(event.chatId(), text);
    }

    private void sendStatusReport(long actorId) {
        Optional<LinkedGroup> groupOpt = monitoredGroupProvider.linkedGroup();
        String groupLine =
                groupOpt.map(
                                g ->
                                        "Kuzatilayotgan guruh: "
                                                + g.chatId()
                                                + (g.title() != null ? " (" + g.title() + ")" : "")
                                                + " ["
                                                + g.source()
                                                + "]")
                        .orElse(
                                "Kuzatilayotgan guruh: ULANMAGAN\n"
                                        + "Tanlash: /set_group <chatId|@username>");

        String workerLine = operationsService.formatWorkerLine();
        List<ExternalSourceView> activeSources = externalSourcesUseCase.listActive();
        OutboxSnapshot outbox = notificationPort.outboxSnapshot();
        Instant now = clock.instant();
        DetectionStats stats = detectionQueryPort.getStats(now.minus(Duration.ofDays(7)), now);

        String text =
                "PosbonOnlineBot (Anti-Userbot) — Faol\n"
                        + "Admin ID: "
                        + actorId
                        + "\n"
                        + "Rejim: "
                        + (properties.telegram().pollingEnabled()
                                ? "POLLING (getUpdates)"
                                : "WEBHOOK")
                        + "\n"
                        + groupLine
                        + "\n"
                        + workerLine
                        + "\nTashqi faol manbalar: "
                        + activeSources.size()
                        + "\nOutbox navbat: "
                        + outbox.pending()
                        + " kutilmoqda / "
                        + outbox.failedLast24h()
                        + " xato (24s)"
                        + "\n7 kunlik natija: "
                        + stats.alertsTotal()
                        + " alert, "
                        + stats.bansCount()
                        + " BAN, "
                        + stats.falsePositivesCount()
                        + " Xato"
                        + "\n\nBuyruqlar ro'yxati: /help";
        notificationPort.sendToAdminChat(text);
    }

    private void sendHelp() {
        String text =
                """
                Admin buyruqlari:
                /start — asosiy interaktiv boshqaruv menyusi
                /status — tizim, guruh va TDLib worker holati
                /group — kuzatilayotgan guruh va botning undagi huquqi
                /set_group <chatId|@username> — kuzatiladigan guruhni tanlash yoki almashtirish
                /unlink_group — kuzatuvni to'xtatish
                /sources — tashqi kuzatiladigan manbalar ro'yxati
                /add_source <@username|chatId> [nomi] — manba qo'shish
                /pause_source <id|chatId|@username> — manbani to'xtatish
                /resume_source <id|chatId|@username> — manbani yoqish
                /whitelist_add <userId|@username> [sabab] — oq ro'yxatga qo'shish
                /whitelist_remove <userId|@username> — oq ro'yxatdan chiqarish
                /suspects — shubhali profillar ro'yxati
                /stats — 7 kunlik statistika
                /digest — 24 soatlik MEDIUM xavf hisoboti
                /tdlib_status — TDLib worker auth/ulash holati
                /tdlib_code <kod> — TDLib Telegram OTP kodini kiritish
                /tdlib_password <parol> — TDLib 2FA parolni kiritish
                /web_login [owner] — Web Admin UI (/admin) uchun bir martalik kod (OWNER faqat bot egasiga)""";
        notificationPort.sendToAdminChat(text);
    }

    private boolean issueWebLoginCode(String[] parts, AdminChatCommandEvent event) {
        long actorId = event.actorTelegramUserId();
        boolean requestedOwner = parts.length >= 2 && "OWNER".equalsIgnoreCase(parts[1]);
        if (requestedOwner && !settingsProvider.configuredOwnerTelegramIds().contains(actorId)) {
            recordAudit(
                    event,
                    "UNAUTHORIZED_OWNER_LOGIN_ATTEMPT",
                    Map.of("command", "/web_login", "requestedRole", "OWNER", "outcome", "DENIED"));
            log.warn("Rejected /web_login owner attempt from non-owner telegramUserId={}", actorId);
            notificationPort.sendToAdminChat(
                    "⛔ Ruxsat yo'q: OWNER kirish kodi faqat bot egasi (TELEGRAM_OWNER_USER_IDS)"
                            + " uchun ruxsat etilgan.\nOddiy kirish uchun /web_login yuboring.");
            return false;
        }
        String requestedRole = requestedOwner ? "OWNER" : "ADMIN";
        try {
            IssuedCode issued = authService.issueOneTimeCode(actorId, requestedRole);
            String baseUrl = properties.telegram().adminPanelBaseUrl();
            String urlLine =
                    baseUrl != null && !baseUrl.isBlank()
                            ? "\nPanel: " + baseUrl
                            : "\nPanel: /admin";
            notificationPort.sendToAdminChat(
                    "Web Admin UI kirish kodi (1 martalik, "
                            + properties.ops().loginCodeTtlMinutes()
                            + " daqiqa amal qiladi):\nKod: "
                            + issued.code()
                            + "\nRol: "
                            + issued.role()
                            + urlLine);
            log.info("Issued web login code for telegramUserId={} role={}", actorId, issued.role());
            return true;
        } catch (RuntimeException ex) {
            log.warn("Web login code issue failed: {}", LogSanitizer.describe(ex));
            notificationPort.sendToAdminChat(
                    "Web login kodi yaratilmadi: JWT_HMAC_SECRET_BASE64 sozlanganini tekshiring.");
            return true;
        }
    }

    private static String normalizeCommand(String token) {
        String cmd = token.trim();
        int atIdx = cmd.indexOf('@');
        if (atIdx >= 0) {
            cmd = cmd.substring(0, atIdx);
        }
        return cmd.toLowerCase(Locale.ROOT);
    }
}
