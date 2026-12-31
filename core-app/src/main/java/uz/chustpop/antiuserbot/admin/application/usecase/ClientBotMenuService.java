package uz.chustpop.antiuserbot.admin.application.usecase;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.UserPreferenceRepository;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.admin.domain.BotTextCatalog;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.EvidenceView;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberDetail;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberSummary;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberPage;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberStats;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberSummary;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.MemberDirectoryFilter;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.domain.MemberNote;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Interactive private-chat Hub for approved tenant clients ({@code CLIENT_ADMIN} and {@code
 * CLIENT_VIEWER}). Every callback checks real-time tenant authorization against PostgreSQL.
 */
@Service
public class ClientBotMenuService {

    static final char CLIENT_HUB = 'K';

    private static final Logger log = LoggerFactory.getLogger(ClientBotMenuService.class);
    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(TASHKENT_ZONE);
    private static final Duration PROMPT_TTL = Duration.ofMinutes(5);
    private static final int PAGE_SIZE = 5;

    private final ChatAccessAuthorizationService authorizationService;
    private final MonitoredChatPort monitoredChatPort;
    private final MemberDirectoryQueryPort memberDirectoryPort;
    private final DetectionQueryPort detectionQueryPort;
    private final ManageExternalSourcesUseCase externalSourcesUseCase;
    private final ExecuteModerationDecisionUseCase moderationUseCase;
    private final ManageWhitelistUseCase whitelistUseCase;
    private final TelegramPublicChatLookupPort publicChatLookupPort;
    private final AdminAuthService authService;
    private final AdminNotificationPort notificationPort;
    private final CallbackTokenService callbackTokens;
    private final AntiUserbotProperties properties;
    private final Clock clock;
    private final AntiScraperService antiScraperService;
    private final UserPreferenceRepository userPreferenceRepository;
    private final PremiumSubscriptionService premiumSubscriptionService;

    private final Map<Long, ClientPrompt> prompts = new ConcurrentHashMap<>();
    private final uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter leadLimiter;

    public ClientBotMenuService(
            ChatAccessAuthorizationService authorizationService,
            MonitoredChatPort monitoredChatPort,
            MemberDirectoryQueryPort memberDirectoryPort,
            DetectionQueryPort detectionQueryPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ManageWhitelistUseCase whitelistUseCase,
            TelegramPublicChatLookupPort publicChatLookupPort,
            AdminAuthService authService,
            AdminNotificationPort notificationPort,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            Clock clock) {
        this(
                authorizationService,
                monitoredChatPort,
                memberDirectoryPort,
                detectionQueryPort,
                externalSourcesUseCase,
                moderationUseCase,
                whitelistUseCase,
                publicChatLookupPort,
                authService,
                notificationPort,
                callbackTokens,
                properties,
                clock,
                null,
                null);
    }

    public ClientBotMenuService(
            ChatAccessAuthorizationService authorizationService,
            MonitoredChatPort monitoredChatPort,
            MemberDirectoryQueryPort memberDirectoryPort,
            DetectionQueryPort detectionQueryPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ManageWhitelistUseCase whitelistUseCase,
            TelegramPublicChatLookupPort publicChatLookupPort,
            AdminAuthService authService,
            AdminNotificationPort notificationPort,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            Clock clock,
            AntiScraperService antiScraperService) {
        this(
                authorizationService,
                monitoredChatPort,
                memberDirectoryPort,
                detectionQueryPort,
                externalSourcesUseCase,
                moderationUseCase,
                whitelistUseCase,
                publicChatLookupPort,
                authService,
                notificationPort,
                callbackTokens,
                properties,
                clock,
                antiScraperService,
                null);
    }

    public ClientBotMenuService(
            ChatAccessAuthorizationService authorizationService,
            MonitoredChatPort monitoredChatPort,
            MemberDirectoryQueryPort memberDirectoryPort,
            DetectionQueryPort detectionQueryPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ManageWhitelistUseCase whitelistUseCase,
            TelegramPublicChatLookupPort publicChatLookupPort,
            AdminAuthService authService,
            AdminNotificationPort notificationPort,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            Clock clock,
            AntiScraperService antiScraperService,
            UserPreferenceRepository userPreferenceRepository) {
        this(
                authorizationService,
                monitoredChatPort,
                memberDirectoryPort,
                detectionQueryPort,
                externalSourcesUseCase,
                moderationUseCase,
                whitelistUseCase,
                publicChatLookupPort,
                authService,
                notificationPort,
                callbackTokens,
                properties,
                clock,
                antiScraperService,
                userPreferenceRepository,
                null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ClientBotMenuService(
            ChatAccessAuthorizationService authorizationService,
            MonitoredChatPort monitoredChatPort,
            MemberDirectoryQueryPort memberDirectoryPort,
            DetectionQueryPort detectionQueryPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ManageWhitelistUseCase whitelistUseCase,
            TelegramPublicChatLookupPort publicChatLookupPort,
            AdminAuthService authService,
            AdminNotificationPort notificationPort,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            Clock clock,
            AntiScraperService antiScraperService,
            UserPreferenceRepository userPreferenceRepository,
            PremiumSubscriptionService premiumSubscriptionService) {
        this.antiScraperService = antiScraperService;
        this.userPreferenceRepository = userPreferenceRepository;
        this.premiumSubscriptionService = premiumSubscriptionService;
        this.authorizationService = authorizationService;
        this.monitoredChatPort = monitoredChatPort;
        this.memberDirectoryPort = memberDirectoryPort;
        this.detectionQueryPort = detectionQueryPort;
        this.externalSourcesUseCase = externalSourcesUseCase;
        this.moderationUseCase = moderationUseCase;
        this.whitelistUseCase = whitelistUseCase;
        this.publicChatLookupPort = publicChatLookupPort;
        this.authService = authService;
        this.notificationPort = notificationPort;
        this.callbackTokens = callbackTokens;
        this.properties = properties;
        this.clock = clock;
        this.leadLimiter =
                new uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter(
                        2, Duration.ofHours(1), clock);
    }

    public boolean hasActiveAccess(long telegramUserId) {
        return !authorizationService.findActiveClientRoles(telegramUserId).isEmpty();
    }

    public boolean hasPendingPrompt(long telegramUserId) {
        ClientPrompt prompt = prompts.get(telegramUserId);
        if (prompt == null) {
            return false;
        }
        if (clock.instant().isAfter(prompt.expiresAt())) {
            prompts.remove(telegramUserId);
            return false;
        }
        return true;
    }

    /** Sends the client hub in OWNER preview mode (does not require a client_chat_roles row). */
    void sendClientHubPreview(
            long ownerUserId, ClientRoleType previewRole, NoticeButton roleSwitchButton) {
        List<MonitoredChat> activeChats = listActiveChats();
        if (activeChats.isEmpty()) {
            notificationPort.sendToChat(
                    ownerUserId,
                    "🧪 Ko'rish rejimi: "
                            + roleUz(previewRole)
                            + "\n\nHozircha faol guruh/kanal yo'q. Mijoz ko'rinishini sinash uchun"
                            + " avval guruhni faollashtiring.",
                    List.of(List.of(roleSwitchButton)));
            return;
        }
        MonitoredChat primary = activeChats.getFirst();
        ClientChatRole syntheticRole = syntheticPreviewRole(primary.id(), ownerUserId, previewRole);
        View view =
                localizeView(
                        ownerUserId,
                        withPreviewBanner(
                                buildHubView(primary, syntheticRole, activeChats.size() > 1),
                                previewRole,
                                roleSwitchButton));
        notificationPort.sendToChat(ownerUserId, view.text(), view.buttons());
    }

    /** Renders the client hub into the current message in OWNER preview mode. */
    void renderClientHubPreview(
            TelegramCallbackReceivedEvent event,
            ClientRoleType previewRole,
            NoticeButton roleSwitchButton) {
        long ownerUserId = event.fromTelegramUserId();
        prompts.remove(ownerUserId);
        List<MonitoredChat> activeChats = listActiveChats();
        if (activeChats.isEmpty()) {
            render(
                    event,
                    new View(
                            "🧪 Ko'rish rejimi: "
                                    + roleUz(previewRole)
                                    + "\n\nHozircha faol guruh/kanal yo'q. Mijoz ko'rinishini"
                                    + " sinash uchun avval guruhni faollashtiring.",
                            List.of(List.of(roleSwitchButton))));
            return;
        }
        MonitoredChat primary = activeChats.getFirst();
        ClientChatRole syntheticRole = syntheticPreviewRole(primary.id(), ownerUserId, previewRole);
        render(
                event,
                withPreviewBanner(
                        buildHubView(primary, syntheticRole, activeChats.size() > 1),
                        previewRole,
                        roleSwitchButton));
    }

    /** Handles client hub callbacks in OWNER preview mode with the selected preview role. */
    void handleClientCallbackPreview(
            TelegramCallbackReceivedEvent event,
            String payload,
            ClientRoleType previewRole,
            NoticeButton roleSwitchButton) {
        List<MonitoredChat> activeChats = listActiveChats();
        if (activeChats.isEmpty()) {
            notificationPort.answerCallback(event.callbackQueryId(), "Faol guruh yo'q", true);
            renderClientHubPreview(event, previewRole, roleSwitchButton);
            return;
        }
        long userId = event.fromTelegramUserId();
        List<ClientChatRole> syntheticRoles =
                activeChats.stream()
                        .map(c -> syntheticPreviewRole(c.id(), userId, previewRole))
                        .toList();
        dispatchClientCallback(event, payload, syntheticRoles, true, roleSwitchButton);
    }

    /** Handles pending client text prompts in OWNER preview mode. */
    boolean handlePendingInputPreview(
            AdminChatCommandEvent event,
            ClientRoleType previewRole,
            NoticeButton roleSwitchButton) {
        ClientPrompt prompt = prompts.get(event.actorTelegramUserId());
        if (prompt == null) {
            return false;
        }
        if (prompt.kind() != PromptKind.SEARCH_MEMBERS
                && previewRole != ClientRoleType.CLIENT_ADMIN) {
            return false;
        }
        if (clock.instant().isAfter(prompt.expiresAt())) {
            prompts.remove(event.actorTelegramUserId());
            return false;
        }
        if (executePendingInput(event, prompt, roleSwitchButton)) {
            prompts.remove(event.actorTelegramUserId());
        }
        return true;
    }

    public void sendClientHub(long telegramUserId) {
        List<ClientChatRole> roles = authorizationService.findActiveClientRoles(telegramUserId);
        if (roles.isEmpty()) {
            return;
        }
        ClientChatRole primary = roles.getFirst();
        monitoredChatPort
                .findById(primary.monitoredChatId())
                .ifPresent(
                        chat -> {
                            View view =
                                    localizeView(
                                            telegramUserId,
                                            buildHubView(chat, primary, roles.size() > 1));
                            notificationPort.sendToChat(
                                    telegramUserId, view.text(), view.buttons());
                        });
    }

    /** Renders the client hub into an existing callback message (used after language change). */
    public void renderClientHubIntoMessage(TelegramCallbackReceivedEvent event) {
        long telegramUserId = event.fromTelegramUserId();
        List<ClientChatRole> roles = authorizationService.findActiveClientRoles(telegramUserId);
        if (roles.isEmpty()) {
            return;
        }
        ClientChatRole primary = roles.getFirst();
        monitoredChatPort
                .findById(primary.monitoredChatId())
                .ifPresent(chat -> render(event, buildHubView(chat, primary, roles.size() > 1)));
    }

    public void sendClientWebLoginCode(long telegramUserId) {
        List<ClientChatRole> roles = authorizationService.findActiveClientRoles(telegramUserId);
        if (roles.isEmpty()) {
            return;
        }
        ClientRoleType highest =
                roles.stream().anyMatch(r -> r.role() == ClientRoleType.CLIENT_ADMIN)
                        ? ClientRoleType.CLIENT_ADMIN
                        : ClientRoleType.CLIENT_VIEWER;
        View view = buildWebLoginView(telegramUserId, highest, roles.getFirst().monitoredChatId());
        notificationPort.sendToChat(telegramUserId, view.text(), view.buttons());
    }

    public boolean cancelPrompt(long telegramUserId) {
        return prompts.remove(telegramUserId) != null;
    }

    public boolean handlePendingInput(AdminChatCommandEvent event) {
        ClientPrompt prompt = prompts.get(event.actorTelegramUserId());
        if (prompt == null) {
            return false;
        }
        if (clock.instant().isAfter(prompt.expiresAt())) {
            prompts.remove(event.actorTelegramUserId());
            return false;
        }
        Optional<ClientChatRole> roleOpt =
                authorizationService.findEffectiveClientRole(
                        prompt.monitoredChatId(), event.actorTelegramUserId());
        if (roleOpt.isEmpty()) {
            prompts.remove(event.actorTelegramUserId());
            notificationPort.sendToChat(
                    event.chatId(), "⛔ Sizning bu guruhdagi ruxsatingiz bekor qilingan.");
            return true;
        }
        if (prompt.kind() != PromptKind.SEARCH_MEMBERS
                && roleOpt.get().role() != ClientRoleType.CLIENT_ADMIN) {
            prompts.remove(event.actorTelegramUserId());
            notificationPort.sendToChat(
                    event.chatId(), "⛔ Sizning bu guruhdagi boshqaruv ruxsatingiz bekor qilingan.");
            return true;
        }
        if (executePendingInput(event, prompt, null)) {
            prompts.remove(event.actorTelegramUserId());
        }
        return true;
    }

    private boolean executePendingInput(
            AdminChatCommandEvent event, ClientPrompt prompt, NoticeButton roleSwitchButton) {
        String text = event.text() != null ? event.text().trim() : "";
        String cid = shortId(prompt.monitoredChatId());
        String actorName =
                event.actorUsername() != null
                        ? "@" + event.actorUsername()
                        : String.valueOf(event.actorTelegramUserId());

        switch (prompt.kind()) {
            case INSPECT_AD -> {
                if (text.isBlank()) {
                    notificationPort.sendToChat(
                            event.chatId(),
                            "Matn bo‘sh. Shubhali kartochkani forward qiling yoki matnini yuboring.",
                            cancelRow(cid, "anti", roleSwitchButton));
                    return false;
                }
                if (antiScraperService == null) {
                    return true;
                }
                var res =
                        antiScraperService.inspectSuspectedAd(
                                prompt.monitoredChatId(),
                                text,
                                event.actorTelegramUserId(),
                                roleOptLabel(
                                        prompt.monitoredChatId(), event.actorTelegramUserId()));
                StringBuilder sb = new StringBuilder();
                sb.append(res.matched() ? "✅ " : "ℹ️ ").append(res.summaryUz()).append("\n\n");
                if (res.matched()) {
                    sb.append("O‘g‘irlanish farqi: ")
                            .append(res.delaySeconds())
                            .append(" soniya\n");
                }
                if (!res.silentJoinersAtLeak().isEmpty()) {
                    sb.append("\n🕵️ Shu paytda yaqinda kirgan jim akkauntlar:\n");
                    for (var j : res.silentJoinersAtLeak().stream().limit(5).toList()) {
                        sb.append("• ID ")
                                .append(j.telegramUserId())
                                .append(" — ")
                                .append(j.messageCount())
                                .append(" xabar\n");
                    }
                }
                notificationPort.sendToChat(
                        event.chatId(),
                        sb.toString(),
                        withRoleSwitch(
                                        new View(
                                                "",
                                                List.of(
                                                        List.of(
                                                                cb(
                                                                        "⬅️ Himoya markazi",
                                                                        "anti:" + cid)))),
                                        roleSwitchButton)
                                .buttons());
                return true;
            }
            case SEARCH_MEMBERS -> {
                if (text.isBlank()) {
                    notificationPort.sendToChat(
                            event.chatId(),
                            "Qidirish uchun ism, @username yoki Telegram ID yozing.",
                            cancelRow(cid, "mem", roleSwitchButton));
                    return false;
                }
                View view = buildSearchResultsView(prompt.monitoredChatId(), text);
                notificationPort.sendToChat(
                        event.chatId(),
                        view.text(),
                        withRoleSwitch(view, roleSwitchButton).buttons());
                return true;
            }
            case ADD_NOTE -> {
                if (text.isBlank()) {
                    notificationPort.sendToChat(
                            event.chatId(),
                            "Izoh bo'sh bo'lishi mumkin emas. Matn yuboring:",
                            cancelRow(cid, "d:" + prompt.targetUserId(), roleSwitchButton));
                    return false;
                }
                memberDirectoryPort.addNote(
                        prompt.monitoredChatId(),
                        prompt.targetUserId(),
                        event.actorTelegramUserId(),
                        actorName,
                        text);
                List<List<NoticeButton>> rows = new ArrayList<>();
                rows.add(
                        List.of(
                                cb(
                                        "👤 A'zo kartochkasi",
                                        "d:" + cid + ":" + prompt.targetUserId())));
                if (roleSwitchButton != null) {
                    rows.add(List.of(roleSwitchButton));
                }
                notificationPort.sendToChat(
                        event.chatId(),
                        "✅ Izoh saqlandi (ID: " + prompt.targetUserId() + ").",
                        rows);
                return true;
            }
            case ADD_SOURCE -> {
                return handleAddClientSource(
                        event, prompt.monitoredChatId(), text, roleSwitchButton);
            }
            case SET_ALERT_CHAT -> {
                Long targetChat =
                        event.forwardedChatId() != null
                                ? event.forwardedChatId()
                                : tryParseLong(text);
                if (targetChat == null) {
                    notificationPort.sendToChat(
                            event.chatId(),
                            "Noto'g'ri chat raqami. Raqamli ID yuboring yoki o'sha chatdan xabar"
                                    + " forward qiling.",
                            cancelRow(cid, "h", roleSwitchButton));
                    return false;
                }
                monitoredChatPort.updateSettings(
                        prompt.monitoredChatId(), null, targetChat, null, null, Optional.empty());
                List<List<NoticeButton>> rows = new ArrayList<>();
                rows.add(List.of(cb("⬅️ Bosh menyu", "h:" + cid)));
                if (roleSwitchButton != null) {
                    rows.add(List.of(roleSwitchButton));
                }
                notificationPort.sendToChat(
                        event.chatId(), "✅ Ogohlantirish chati yangilandi: " + targetChat, rows);
                return true;
            }
        }
        return true;
    }

    private List<List<NoticeButton>> cancelRow(
            String cid, String target, NoticeButton roleSwitchButton) {
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("❌ Bekor qilish", "q:" + cid + ":" + target)));
        if (roleSwitchButton != null) {
            rows.add(List.of(roleSwitchButton));
        }
        return rows;
    }

    public void handleClientCallback(TelegramCallbackReceivedEvent event, String payload) {
        long userId = event.fromTelegramUserId();
        List<ClientChatRole> roles = authorizationService.findActiveClientRoles(userId);
        if (roles.isEmpty()) {
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    "Ruxsat yo'q yoki sizning kirishingiz bekor qilingan",
                    true);
            return;
        }
        dispatchClientCallback(event, payload, roles, false, null);
    }

    private void dispatchClientCallback(
            TelegramCallbackReceivedEvent event,
            String payload,
            List<ClientChatRole> roles,
            boolean previewMode,
            NoticeButton roleSwitchButton) {
        long userId = event.fromTelegramUserId();
        String[] seg = payload.split(":");
        String cmd = seg[0];
        if ("sw".equals(cmd)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            render(event, withRoleSwitch(buildChatSwitcherView(roles), roleSwitchButton));
            return;
        }
        if ("q".equals(cmd)) {
            prompts.remove(userId);
            notificationPort.answerCallback(event.callbackQueryId(), "Bekor qilindi", false);
            String targetChatPrefix = seg.length >= 2 ? seg[1] : "";
            String returnTo = seg.length >= 3 ? seg[2] : "h";
            ClientChatRole targetRole =
                    roles.stream()
                            .filter(
                                    r ->
                                            shortId(r.monitoredChatId())
                                                    .equalsIgnoreCase(targetChatPrefix))
                            .findFirst()
                            .orElse(roles.getFirst());
            boolean write = targetRole.role() == ClientRoleType.CLIENT_ADMIN;
            monitoredChatPort
                    .findById(targetRole.monitoredChatId())
                    .ifPresent(
                            c -> {
                                View back =
                                        switch (returnTo) {
                                            case "src" ->
                                                    withRoleSwitch(
                                                            buildSourcesView(c), roleSwitchButton);
                                            case "mem" ->
                                                    withRoleSwitch(
                                                            buildMembersView(c, "ALL", 0),
                                                            roleSwitchButton);
                                            case "d" -> {
                                                Long uid =
                                                        seg.length >= 4
                                                                ? tryParseLong(seg[3])
                                                                : null;
                                                yield uid != null
                                                        ? withRoleSwitch(
                                                                buildMemberDetailView(
                                                                        c, uid, write, "mem"),
                                                                roleSwitchButton)
                                                        : (previewMode
                                                                ? withPreviewBanner(
                                                                        buildHubView(
                                                                                c,
                                                                                targetRole,
                                                                                roles.size() > 1),
                                                                        targetRole.role(),
                                                                        roleSwitchButton)
                                                                : buildHubView(
                                                                        c,
                                                                        targetRole,
                                                                        roles.size() > 1));
                                            }
                                            default ->
                                                    previewMode
                                                            ? withPreviewBanner(
                                                                    buildHubView(
                                                                            c,
                                                                            targetRole,
                                                                            roles.size() > 1),
                                                                    targetRole.role(),
                                                                    roleSwitchButton)
                                                            : buildHubView(
                                                                    c,
                                                                    targetRole,
                                                                    roles.size() > 1);
                                        };
                                render(event, back);
                            });
            return;
        }

        String chatPrefix = seg.length >= 2 ? seg[1] : "";
        Optional<ClientChatRole> matchedRoleOpt =
                roles.stream()
                        .filter(r -> shortId(r.monitoredChatId()).equalsIgnoreCase(chatPrefix))
                        .findFirst();
        if (matchedRoleOpt.isEmpty()) {
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Bu guruhga kirish ruxsatingiz yo'q", true);
            return;
        }
        ClientChatRole role = matchedRoleOpt.get();
        Optional<MonitoredChat> chatOpt =
                monitoredChatPort.findById(role.monitoredChatId()).filter(MonitoredChat::isActive);
        if (chatOpt.isEmpty()) {
            notificationPort.answerCallback(event.callbackQueryId(), "Guruh faol emas", true);
            return;
        }
        MonitoredChat chat = chatOpt.get();
        boolean canWrite = role.role() == ClientRoleType.CLIENT_ADMIN;

        switch (cmd) {
            case "h" -> {
                prompts.remove(userId);
                notificationPort.answerCallback(event.callbackQueryId(), "Yangilandi", false);
                View hub = buildHubView(chat, role, roles.size() > 1);
                render(
                        event,
                        previewMode ? withPreviewBanner(hub, role.role(), roleSwitchButton) : hub);
            }
            case "mem" -> {
                String filter = seg.length >= 3 ? seg[2] : "ALL";
                int page = seg.length >= 4 ? parseInt(seg[3], 0) : 0;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(buildMembersView(chat, filter, page), roleSwitchButton));
            }
            case "qmem" -> {
                setPrompt(userId, PromptKind.SEARCH_MEMBERS, chat.id(), 0L);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Qidiruv so'zini yuboring", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        "🔍 A'zo qidirish ("
                                                + chat.title()
                                                + ")\n\n"
                                                + "Ism, @username yoki Telegram ID raqamini"
                                                + " yuboring:",
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "❌ Bekor qilish",
                                                                "q:"
                                                                        + shortId(chat.id())
                                                                        + ":mem")))),
                                roleSwitchButton));
            }
            case "wl" -> {
                int page = seg.length >= 3 ? parseInt(seg[2], 0) : 0;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, withRoleSwitch(buildMembersView(chat, "WL", page), roleSwitchButton));
            }
            case "sus" -> {
                String level = seg.length >= 3 ? seg[2] : "ALL";
                int page = seg.length >= 4 ? parseInt(seg[3], 0) : 0;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(buildSuspectsView(chat, level, page), roleSwitchButton));
            }
            case "d" -> {
                Long tgId = seg.length >= 3 ? tryParseLong(seg[2]) : null;
                if (tgId == null) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Noto'g'ri ID", true);
                    return;
                }
                String from = seg.length >= 4 ? seg[3] : "mem";
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(
                                buildMemberDetailView(chat, tgId, canWrite, from),
                                roleSwitchButton));
            }
            case "st" -> {
                int days = seg.length >= 3 ? parseInt(seg[2], 7) : 7;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, withRoleSwitch(buildStatsView(chat, days), roleSwitchButton));
            }
            case "dg" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, withRoleSwitch(buildDigestView(chat), roleSwitchButton));
            }
            case "web" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "Kod yaratildi", false);
                render(
                        event,
                        withRoleSwitch(
                                buildWebLoginView(userId, role.role(), chat.id(), previewMode),
                                roleSwitchButton));
            }
            case "faq" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        AdminBotMenuService.FAQ_TEXT,
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "👁 Namuna ogohlantirish",
                                                                "demo:" + shortId(chat.id())),
                                                        cb(
                                                                "💎 Bepul va Premium",
                                                                "plans:" + shortId(chat.id()))),
                                                List.of(
                                                        cb(
                                                                "⬅️ Bosh menyu",
                                                                "h:" + shortId(chat.id()))))),
                                roleSwitchButton));
            }
            case "demo" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        AdminBotMenuService.DEMO_ALERT_TEXT,
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "💎 Bepul va Premium",
                                                                "plans:" + shortId(chat.id())),
                                                        cb(
                                                                "❓ Savol-javob",
                                                                "faq:" + shortId(chat.id()))),
                                                List.of(
                                                        cb(
                                                                "⬅️ Bosh menyu",
                                                                "h:" + shortId(chat.id()))))),
                                roleSwitchButton));
            }
            case "plans" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                String statusBanner = "🆓 Joriy obuna holati: Bepul rejim\n\n";
                if (premiumSubscriptionService != null) {
                    var activeSub =
                            premiumSubscriptionService.findActiveSubscription(userId, chat.id());
                    if (activeSub.isPresent()) {
                        var sub = activeSub.get();
                        String until =
                                sub.endsAt() != null
                                        ? SHORT_DT.format(sub.endsAt()) + " gacha"
                                        : "muddatsiz";
                        statusBanner =
                                "⭐ Joriy obuna: FAOL (" + sub.planCode() + " · " + until + ")\n\n";
                    }
                }
                List<List<NoticeButton>> pRows = new ArrayList<>();
                pRows.add(
                        List.of(
                                cb("📩 Premium so'rash", "lead:" + shortId(chat.id()) + ":prem"),
                                cb("🔎 Guruh auditi", "lead:" + shortId(chat.id()) + ":aud")));
                if (!properties.telegram().premiumContactUsername().isBlank()) {
                    pRows.add(
                            List.of(
                                    NoticeButton.link(
                                            "💬 Admin bilan bog'lanish",
                                            "https://t.me/"
                                                    + properties
                                                            .telegram()
                                                            .premiumContactUsername())));
                }
                pRows.add(
                        List.of(
                                cb("❓ Savol-javob", "faq:" + shortId(chat.id())),
                                cb("⬅️ Bosh menyu", "h:" + shortId(chat.id()))));
                render(
                        event,
                        withRoleSwitch(
                                new View(statusBanner + AdminBotMenuService.PRICING_TEXT, pRows),
                                roleSwitchButton));
            }
            case "lead" -> {
                boolean isAudit = seg.length >= 3 && "aud".equals(seg[2]);
                String kind = isAudit ? "Guruh auditi" : "Premium ulash";
                String who =
                        event.fromUsername() != null && !event.fromUsername().isBlank()
                                ? "@" + event.fromUsername()
                                : "ID " + userId;
                boolean alreadyOpen = false;
                if (!previewMode && premiumSubscriptionService != null) {
                    var outcome =
                            premiumSubscriptionService.submitRequest(
                                    userId,
                                    event.fromUsername(),
                                    who,
                                    chat.id(),
                                    isAudit ? "AUDIT" : "PREMIUM",
                                    null,
                                    "Telegram Bot (mijoz menyusi: " + chat.title() + ")");
                    if (outcome.rateLimited()) {
                        notificationPort.answerCallback(
                                event.callbackQueryId(),
                                "Soatiga maksimal 3 ta so'rov yuborish mumkin",
                                true);
                        return;
                    }
                    alreadyOpen = outcome.alreadyOpen();
                } else if (!previewMode && !leadLimiter.tryAcquire(String.valueOf(userId))) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(),
                            "Soatiga maksimal 2 ta so'rov yuborish mumkin",
                            true);
                    return;
                }
                if (!alreadyOpen) {
                    notificationPort.sendToAdminChat(
                            "📩 Yangi so'rov ("
                                    + kind
                                    + (previewMode ? " — sinov" : "")
                                    + ")\n\n"
                                    + "Mijoz: "
                                    + who
                                    + " (ID: "
                                    + userId
                                    + ")\nChat: "
                                    + chat.title()
                                    + " ("
                                    + chat.telegramChatId()
                                    + ")");
                }
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        alreadyOpen
                                ? "Avvalgi so'rovingiz ko'rib chiqilmoqda"
                                : "So'rov yuborildi!",
                        false);
                String replyText =
                        alreadyOpen
                                ? "⏳ Sizning avvalgi \""
                                        + kind
                                        + "\" so'rovingiz allaqachon ro'yxatga olingan va ko'rib"
                                        + " chiqilmoqda."
                                : "✅ So'rovingiz qabul qilindi va ro'yxatga saqlandi!\n\nXizmat turi: "
                                        + kind
                                        + "\nTez orada siz bilan bog'lanamiz.";
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        replyText,
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "⬅️ Bosh menyu",
                                                                "h:" + shortId(chat.id()))))),
                                roleSwitchButton));
            }
            case "anti" -> {
                String cid = shortId(chat.id());
                if (antiScraperService == null) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Bu bo‘lim hozircha faol emas", true);
                    return;
                }
                String sub = seg.length >= 3 ? seg[2] : "menu";
                if ("insp".equals(sub)) {
                    if (!canWrite) {
                        notificationPort.answerCallback(
                                event.callbackQueryId(), "Faqat ko‘rish rejimi", true);
                        return;
                    }
                    setPrompt(userId, PromptKind.INSPECT_AD, chat.id(), 0L);
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Kartochkani yuboring", false);
                    render(
                            event,
                            withRoleSwitch(
                                    new View(
                                            "🔍 O‘g‘irlangan e’lonni tekshirish ("
                                                    + chat.title()
                                                    + ")\n\n"
                                                    + "Raqobatchi bot yoki yopiq guruhdan olingan"
                                                    + " kartochkani shu yerga forward qiling yoki"
                                                    + " matnini yuboring.",
                                            cancelRow(cid, "anti", roleSwitchButton)),
                                    roleSwitchButton));
                    return;
                }
                if ("sus".equals(sub)) {
                    var items = antiScraperService.findSuspectCandidates(chat.id(), 1, 10);
                    StringBuilder sb =
                            new StringBuilder(
                                    "🕵️ Ehtimoliy yashirin akkauntlar ("
                                            + items.size()
                                            + " ta)\n\n");
                    if (items.isEmpty()) {
                        sb.append("Hozircha tasdiqlangan sizish oynasiga tushgan nomzodlar yo‘q.");
                    } else {
                        for (int i = 0; i < items.size(); i++) {
                            var s = items.get(i);
                            String who =
                                    s.username() != null && !s.username().isBlank()
                                            ? "@" + s.username()
                                            : (s.firstName() != null ? s.firstName() : "Nomsiz");
                            sb.append(i + 1)
                                    .append(") ")
                                    .append(who)
                                    .append(" — ")
                                    .append(s.leakWindowHits())
                                    .append(" sizish · ")
                                    .append(s.messageCount())
                                    .append(" xabar\n   ID: ")
                                    .append(s.telegramUserId())
                                    .append('\n');
                        }
                        sb.append("\nℹ️ Bu bevosita isbot emas — tekshiruv uchun nomzodlar.");
                    }
                    notificationPort.answerCallback(event.callbackQueryId(), "", false);
                    render(
                            event,
                            withRoleSwitch(
                                    new View(
                                            sb.toString(),
                                            List.of(List.of(cb("⬅️ Orqaga", "anti:" + cid)))),
                                    roleSwitchButton));
                    return;
                }
                if ("wl".equals(sub)) {
                    var rules = antiScraperService.listWatchlist(chat.id());
                    StringBuilder sb =
                            new StringBuilder("🚫 Bot qora ro‘yxati (" + rules.size() + " ta)\n\n");
                    for (var w : rules.stream().limit(10).toList()) {
                        sb.append(w.active() ? "🟢 " : "⏸ ")
                                .append(w.patternValue())
                                .append(" — ")
                                .append(w.label())
                                .append('\n');
                    }
                    notificationPort.answerCallback(event.callbackQueryId(), "", false);
                    render(
                            event,
                            withRoleSwitch(
                                    new View(
                                            sb.toString(),
                                            List.of(List.of(cb("⬅️ Orqaga", "anti:" + cid)))),
                                    roleSwitchButton));
                    return;
                }
                if ("cadd".equals(sub) && canWrite) {
                    var trap =
                            antiScraperService.createCanaryTrap(
                                    chat.id(),
                                    null,
                                    null,
                                    "Mijoz panelidan yaratilgan",
                                    userId,
                                    "CLIENT_ADMIN");
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Tuzoq e’lon yaratildi", false);
                    render(
                            event,
                            withRoleSwitch(
                                    new View(
                                            "🪤 Tuzoq e’lon tayyor! (#"
                                                    + trap.canaryCode()
                                                    + ")\n\n"
                                                    + "Guruhga joylab ko‘ring:\n\n"
                                                    + trap.messageText(),
                                            List.of(List.of(cb("⬅️ Orqaga", "anti:" + cid)))),
                                    roleSwitchButton));
                    return;
                }
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                List<List<NoticeButton>> antiRows = new ArrayList<>();
                if (canWrite) {
                    antiRows.add(
                            List.of(
                                    cb("🔍 E’lonni tekshirish", "anti:" + cid + ":insp"),
                                    cb("🕵️ Nomzodlar", "anti:" + cid + ":sus")));
                    antiRows.add(
                            List.of(
                                    cb("🪤 Tuzoq e’lon yaratish", "anti:" + cid + ":cadd"),
                                    cb("🚫 Qora ro‘yxat", "anti:" + cid + ":wl")));
                } else {
                    antiRows.add(
                            List.of(
                                    cb("🕵️ Nomzodlar", "anti:" + cid + ":sus"),
                                    cb("🚫 Qora ro‘yxat", "anti:" + cid + ":wl")));
                }
                antiRows.add(List.of(cb("⬅️ Bosh menyu", "h:" + cid)));
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        "🪤 O‘g‘irlanishga qarshi ("
                                                + chat.title()
                                                + ")\n\n"
                                                + "Shubhali zakaz kartochkasini tekshirish, tuzoq"
                                                + " e’lon yaratish va sizish oynasidagi jim"
                                                + " akkauntlarni ko‘rish.",
                                        antiRows),
                                roleSwitchButton));
            }
            case "src" -> {
                if (!canWrite) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Faqat ko'rish rejimi", true);
                    return;
                }
                if (seg.length >= 3 && "add".equals(seg[2])) {
                    if (previewMode) {
                        notificationPort.answerCallback(
                                event.callbackQueryId(),
                                "Ko‘rish rejimi: haqiqiy manba qo‘shilmaydi",
                                true);
                        return;
                    }
                    setPrompt(userId, PromptKind.ADD_SOURCE, chat.id(), 0L);
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Manbani yuboring", false);
                    render(
                            event,
                            withRoleSwitch(
                                    new View(
                                            "📡 Yangi tashqi manba qo'shish ("
                                                    + chat.title()
                                                    + ")\n\n"
                                                    + "@username, guruh raqami (ID, masalan:"
                                                    + " -100...) yuboring yoki o'sha kanaldan xabar"
                                                    + " forward qiling.",
                                            List.of(
                                                    List.of(
                                                            cb(
                                                                    "❌ Bekor qilish",
                                                                    "q:"
                                                                            + shortId(chat.id())
                                                                            + ":src")))),
                                    roleSwitchButton));
                } else {
                    notificationPort.answerCallback(event.callbackQueryId(), "", false);
                    render(event, withRoleSwitch(buildSourcesView(chat), roleSwitchButton));
                }
            }
            case "stog" -> {
                if (!canWrite || seg.length < 3) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                    return;
                }
                if (previewMode) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(),
                            "Ko‘rish rejimi: manba holati o‘zgartirilmaydi",
                            true);
                    return;
                }
                Optional<ExternalSourceView> found = findTenantSource(chat.id(), seg[2]);
                if (found.isEmpty()) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Manba topilmadi", true);
                    return;
                }
                ExternalSourceView src = found.get();
                String next = "ACTIVE".equalsIgnoreCase(src.status()) ? "PAUSED" : "ACTIVE";
                externalSourcesUseCase.updateStatus(src.id(), next, Optional.of(src.version()));
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        "ACTIVE".equals(next) ? "Manba yoqildi" : "Manba to'xtatildi",
                        false);
                render(event, withRoleSwitch(buildSourcesView(chat), roleSwitchButton));
            }
            case "sdel" -> {
                if (!canWrite || seg.length < 3) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                    return;
                }
                Optional<ExternalSourceView> found = findTenantSource(chat.id(), seg[2]);
                if (found.isEmpty()) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Manba topilmadi", true);
                    return;
                }
                ExternalSourceView src = found.get();
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        "🗑 Manbani o'chirishni tasdiqlang:\n\n"
                                                + "Nomi: "
                                                + src.title()
                                                + (src.username() != null
                                                        ? "\nManzil: @" + src.username()
                                                        : ""),
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "✅ Ha, o'chirish",
                                                                "sdelo:"
                                                                        + shortId(chat.id())
                                                                        + ":"
                                                                        + shortId(src.id())),
                                                        cb(
                                                                "❌ Bekor qilish",
                                                                "src:" + shortId(chat.id()))))),
                                roleSwitchButton));
            }
            case "sdelo" -> {
                if (!canWrite || seg.length < 3) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                    return;
                }
                if (previewMode) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Ko‘rish rejimi: manba o‘chirilmaydi", true);
                    return;
                }
                Optional<ExternalSourceView> found = findTenantSource(chat.id(), seg[2]);
                if (found.isEmpty()) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Manba topilmadi", true);
                    return;
                }
                ExternalSourceView src = found.get();
                externalSourcesUseCase.remove(src.id(), Optional.of(src.version()));
                notificationPort.answerCallback(event.callbackQueryId(), "Manba o'chirildi", false);
                render(event, withRoleSwitch(buildSourcesView(chat), roleSwitchButton));
            }
            case "al" -> {
                if (!canWrite) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Faqat ko'rish rejimi", true);
                    return;
                }
                if (previewMode) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(),
                            "Ko‘rish rejimi: xabar chati o‘zgartirilmaydi",
                            true);
                    return;
                }
                setPrompt(userId, PromptKind.SET_ALERT_CHAT, chat.id(), 0L);
                notificationPort.answerCallback(event.callbackQueryId(), "Chat ID yuboring", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        "🔔 Ogohlantirish chati ("
                                                + chat.title()
                                                + ")\n\nJoriy chat: "
                                                + (chat.alertChatId() != null
                                                        ? chat.alertChatId()
                                                        : "o'zingiz")
                                                + "\n\nYangi chat ID raqamini yuboring"
                                                + " (o'zingizniki yoki boshqaruv guruhingizniki).",
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "❌ Bekor qilish",
                                                                "q:"
                                                                        + shortId(chat.id())
                                                                        + ":h")))),
                                roleSwitchButton));
            }
            case "nt" -> {
                if (!canWrite || seg.length < 3) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                    return;
                }
                if (previewMode) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(),
                            "Ko‘rish rejimi: haqiqiy izoh saqlanmaydi",
                            true);
                    return;
                }
                Long tgId = tryParseLong(seg[2]);
                if (tgId == null) {
                    return;
                }
                setPrompt(userId, PromptKind.ADD_NOTE, chat.id(), tgId);
                notificationPort.answerCallback(event.callbackQueryId(), "Izoh yozing", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        "📝 Admin izohi qo'shish (Telegram ID: "
                                                + tgId
                                                + ")\n\nIzoh matnini yuboring (max 500 belgi):",
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "❌ Bekor qilish",
                                                                "q:"
                                                                        + shortId(chat.id())
                                                                        + ":d:"
                                                                        + tgId)))),
                                roleSwitchButton));
            }
            case "a" -> {
                // a:<shortChat>:<code:B|U|M1|M24|M168|UM|K|W|F|UF>:<tgId>
                if (!canWrite || seg.length < 4) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Faqat ko'rish rejimi", true);
                    return;
                }
                String code = seg[2];
                Long tgId = tryParseLong(seg[3]);
                if (tgId == null) {
                    return;
                }
                if ("W".equals(code) || "F".equals(code) || "UF".equals(code)) {
                    runClientModeration(event, chat, code, tgId, previewMode, roleSwitchButton);
                    return;
                }
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
                        withRoleSwitch(
                                new View(
                                        "⚠️ Amalni tasdiqlang: "
                                                + describeCode(code)
                                                + "\nGuruh: "
                                                + chat.title()
                                                + "\nTelegram ID: "
                                                + tgId,
                                        List.of(
                                                List.of(
                                                        cb(
                                                                "✅ Ha, bajarish",
                                                                "ok:"
                                                                        + shortId(chat.id())
                                                                        + ":"
                                                                        + code
                                                                        + ":"
                                                                        + tgId),
                                                        cb(
                                                                "❌ Bekor qilish",
                                                                "d:"
                                                                        + shortId(chat.id())
                                                                        + ":"
                                                                        + tgId)))),
                                roleSwitchButton));
            }
            case "ok" -> {
                if (!canWrite || seg.length < 4) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                    return;
                }
                Long tgId = tryParseLong(seg[3]);
                if (tgId != null) {
                    runClientModeration(event, chat, seg[2], tgId, previewMode, roleSwitchButton);
                }
            }
            default -> notificationPort.answerCallback(event.callbackQueryId(), "", false);
        }
    }

    private void runClientModeration(
            TelegramCallbackReceivedEvent event,
            MonitoredChat chat,
            String code,
            long tgId,
            boolean previewMode,
            NoticeButton roleSwitchButton) {
        if (previewMode) {
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    "Ko‘rish rejimi: haqiqiy moderatsiya bajarilmaydi",
                    true);
            render(
                    event,
                    withRoleSwitch(
                            buildMemberDetailView(chat, tgId, true, "mem"), roleSwitchButton));
            return;
        }
        if ("UF".equals(code)) {
            String actor =
                    event.fromUsername() != null && !event.fromUsername().isBlank()
                            ? "@" + event.fromUsername()
                            : String.valueOf(event.fromTelegramUserId());
            boolean removed =
                    whitelistUseCase.removeFromWhitelistForChat(
                            chat.id(), tgId, event.fromTelegramUserId(), actor);
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    removed ? "Oq ro'yxatdan chiqarildi" : "Topilmadi",
                    !removed);
            render(
                    event,
                    withRoleSwitch(
                            buildMemberDetailView(chat, tgId, true, "mem"), roleSwitchButton));
            return;
        }
        DecisionAction action;
        Integer durationHours = null;
        switch (code) {
            case "B" -> action = DecisionAction.BAN;
            case "U" -> action = DecisionAction.UNBAN;
            case "M1" -> {
                action = DecisionAction.MUTE;
                durationHours = 1;
            }
            case "M24" -> {
                action = DecisionAction.MUTE;
                durationHours = 24;
            }
            case "M168" -> {
                action = DecisionAction.MUTE;
                durationHours = 168;
            }
            case "UM" -> action = DecisionAction.UNMUTE;
            case "K" -> action = DecisionAction.KICK;
            case "W" -> action = DecisionAction.WATCH;
            case "F" -> action = DecisionAction.FALSE_POSITIVE;
            default -> {
                notificationPort.answerCallback(event.callbackQueryId(), "Noma'lum amal", true);
                return;
            }
        }
        String actor =
                event.fromUsername() != null && !event.fromUsername().isBlank()
                        ? "@" + event.fromUsername()
                        : String.valueOf(event.fromTelegramUserId());
        try {
            DecisionResult res =
                    moderationUseCase.execute(
                            new ModerationCommand(
                                    chat.id(),
                                    tgId,
                                    null,
                                    action,
                                    durationHours,
                                    event.fromTelegramUserId(),
                                    actor,
                                    previewMode ? "OWNER" : "CLIENT_ADMIN",
                                    previewMode
                                            ? "OWNER sinov rejimi (CLIENT_ADMIN)"
                                            : "Mijoz Bot menyusi orqali",
                                    false));
            notificationPort.answerCallback(event.callbackQueryId(), res.message(), !res.applied());
        } catch (RuntimeException ex) {
            log.warn("Client bot moderation failed: {}", LogSanitizer.describe(ex));
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    "Amal bajarilmadi. Birozdan keyin qayta urinib ko‘ring.",
                    true);
        }
        render(
                event,
                withRoleSwitch(buildMemberDetailView(chat, tgId, true, "mem"), roleSwitchButton));
    }

    private boolean handleAddClientSource(
            AdminChatCommandEvent event,
            UUID monitoredChatId,
            String text,
            NoticeButton roleSwitchButton) {
        String cid = shortId(monitoredChatId);
        if (event.forwardedChatId() != null) {
            long chatId = event.forwardedChatId();
            String title =
                    event.forwardedChatTitle() != null && !event.forwardedChatTitle().isBlank()
                            ? event.forwardedChatTitle()
                            : "Manba " + chatId;
            String type =
                    "channel".equalsIgnoreCase(event.forwardedChatType())
                            ? "CHANNEL"
                            : ("supergroup".equalsIgnoreCase(event.forwardedChatType())
                                    ? "SUPERGROUP"
                                    : "GROUP");
            ExternalSourceView saved =
                    externalSourcesUseCase.registerOrReactivate(
                            new RegisterExternalSourceCommand(
                                    monitoredChatId,
                                    chatId,
                                    event.forwardedChatUsername(),
                                    title,
                                    type,
                                    event.forwardedChatUsername() != null
                                            ? "https://t.me/" + event.forwardedChatUsername()
                                            : null));
            List<List<NoticeButton>> rows = new ArrayList<>();
            rows.add(List.of(cb("📡 Manbalar", "src:" + cid)));
            if (roleSwitchButton != null) {
                rows.add(List.of(roleSwitchButton));
            }
            notificationPort.sendToChat(
                    event.chatId(), "✅ Manba qo'shildi: " + saved.title(), rows);
            return true;
        }
        String[] parts = text.split("\\s+", 2);
        if (parts[0].isBlank()) {
            notificationPort.sendToChat(
                    event.chatId(),
                    "@username, guruh raqami (-100...) yuboring yoki xabar forward qiling.",
                    cancelRow(cid, "src", roleSwitchButton));
            return false;
        }
        Long chatId = tryParseLong(parts[0]);
        String explicitTitle = parts.length > 1 ? parts[1].trim() : null;
        if (chatId != null && chatId < 0) {
            ExternalSourceView saved =
                    externalSourcesUseCase.registerOrReactivate(
                            new RegisterExternalSourceCommand(
                                    monitoredChatId,
                                    chatId,
                                    null,
                                    explicitTitle != null && !explicitTitle.isBlank()
                                            ? explicitTitle
                                            : "Manba " + chatId,
                                    String.valueOf(chatId).startsWith("-100") ? "CHANNEL" : "GROUP",
                                    null));
            List<List<NoticeButton>> rows = new ArrayList<>();
            rows.add(List.of(cb("📡 Manbalar", "src:" + cid)));
            if (roleSwitchButton != null) {
                rows.add(List.of(roleSwitchButton));
            }
            notificationPort.sendToChat(
                    event.chatId(), "✅ Manba qo'shildi: " + saved.title(), rows);
            return true;
        }
        Optional<PublicChatInfo> lookedUp = publicChatLookupPort.lookupPublicChat(parts[0]);
        if (lookedUp.isEmpty()) {
            notificationPort.sendToChat(
                    event.chatId(),
                    "Ommaviy manba topilmadi. Guruh raqami (-100...) yuboring yoki xabar forward"
                            + " qiling.",
                    cancelRow(cid, "src", roleSwitchButton));
            return false;
        }
        PublicChatInfo info = lookedUp.get();
        ExternalSourceView saved =
                externalSourcesUseCase.registerOrReactivate(
                        new RegisterExternalSourceCommand(
                                monitoredChatId,
                                info.chatId(),
                                info.username(),
                                explicitTitle != null && !explicitTitle.isBlank()
                                        ? explicitTitle
                                        : info.title(),
                                info.sourceType(),
                                info.username() != null
                                        ? "https://t.me/" + info.username()
                                        : null));
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("📡 Manbalar", "src:" + cid)));
        if (roleSwitchButton != null) {
            rows.add(List.of(roleSwitchButton));
        }
        notificationPort.sendToChat(event.chatId(), "✅ Manba qo'shildi: " + saved.title(), rows);
        return true;
    }

    private View buildHubView(MonitoredChat chat, ClientChatRole role, boolean hasMultipleChats) {
        ChatMemberStats ms = memberDirectoryPort.getMemberStats(chat.id());
        Instant now = clock.instant();
        DetectionStats d24 =
                detectionQueryPort.getStatsForChat(chat.id(), now.minus(Duration.ofHours(24)), now);
        String cid = shortId(chat.id());
        boolean canWrite = role.role() == ClientRoleType.CLIENT_ADMIN;
        String rights =
                chat.botIsAdmin()
                        ? (chat.botCanBan()
                                ? "✅ Admin (bloklash huquqi bor)"
                                : "⚠️ Bloklash huquqi yo'q")
                        : "⚠️ Admin emas";

        String text =
                "🛡 PosbonOnlineBot — Guruh Boshqaruv Markazi\n\n"
                        + "📌 "
                        + chat.title()
                        + " ("
                        + chatTypeUz(chat.chatType())
                        + ")\n"
                        + "👤 Sizning rolingiz: "
                        + roleUz(role.role())
                        + (canWrite ? " (to'liq boshqaruv)" : " (faqat ko'rish)")
                        + "\n🔑 Bot huquqi: "
                        + rights
                        + "\n\n👥 A'zolar: "
                        + ms.totalMembers()
                        + " jami · "
                        + ms.activeMembers()
                        + " faol · +"
                        + ms.joinedLast24h()
                        + " (24 soat)\n"
                        + "🔇 Cheklangan: "
                        + ms.mutedMembers()
                        + " · 🚫 Bloklangan: "
                        + ms.bannedMembers()
                        + "\n🚨 Xavfli (o'rtacha+): "
                        + ms.suspiciousMembers()
                        + " · 📊 24 soat ogohlantirish: "
                        + d24.alertsTotal()
                        + "\n\nBo'limni tanlang:";

        List<List<NoticeButton>> rows = new ArrayList<>();
        if (hasMultipleChats) {
            rows.add(List.of(cb("🔄 Guruhni tanlash", "sw")));
        }
        rows.add(
                List.of(
                        cb("👥 Barcha a'zolar", "mem:" + cid + ":ALL:0"),
                        cb("🚨 Shubhali a'zolar", "sus:" + cid + ":ALL:0")));
        rows.add(
                List.of(
                        cb("📊 Statistika", "st:" + cid + ":7"),
                        cb("📋 Kunlik hisobot", "dg:" + cid)));
        if (antiScraperService != null) {
            rows.add(
                    canWrite
                            ? List.of(
                                    cb("🔍 E’lonni tekshirish", "anti:" + cid + ":insp"),
                                    cb("🪤 O‘g‘irlanishga qarshi", "anti:" + cid))
                            : List.of(cb("🪤 O‘g‘irlanishga qarshi", "anti:" + cid)));
        }
        rows.add(List.of(cb("🌐 Web Panelga kirish", "web:" + cid)));
        if (canWrite) {
            rows.add(
                    List.of(
                            cb("📡 Tashqi manbalar", "src:" + cid),
                            cb("✅ Oq ro'yxat", "wl:" + cid + ":0")));
            rows.add(List.of(cb("🔔 Xabar chati", "al:" + cid)));
        }
        rows.add(
                List.of(
                        cb("❓ Savol-javob", "faq:" + cid),
                        cb("💎 Bepul va Premium", "plans:" + cid)));
        rows.add(
                List.of(
                        NoticeButton.callback(
                                BotTextCatalog.t(
                                        "lang.button",
                                        languageOf(
                                                role.telegramUserId() != null
                                                        ? role.telegramUserId()
                                                        : 0L)),
                                callbackTokens.signAdminCallback(
                                        AdminBotMenuService.LANG_SWITCH, "menu")),
                        cb("🔄 Yangilash", "h:" + cid)));
        return new View(text, rows);
    }

    private View buildChatSwitcherView(List<ClientChatRole> roles) {
        List<MonitoredChat> chats =
                monitoredChatPort.listByIds(
                        roles.stream().map(ClientChatRole::monitoredChatId).toList());
        StringBuilder sb = new StringBuilder("🔄 Kuzatilayotgan guruh/kanallaringiz:\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        for (MonitoredChat c : chats) {
            String roleLabel =
                    roles.stream()
                            .filter(r -> r.monitoredChatId().equals(c.id()))
                            .map(r -> roleUz(r.role()))
                            .findFirst()
                            .orElse("");
            sb.append("• ").append(c.title()).append(" — ").append(roleLabel).append('\n');
            rows.add(List.of(cb("🛡 " + truncate(c.title(), 26), "h:" + shortId(c.id()))));
        }
        return new View(sb.toString().trim(), rows);
    }

    private View buildMembersView(MonitoredChat chat, String filter, int page) {
        String status =
                switch (filter) {
                    case "ACTIVE", "RESTRICTED", "KICKED", "LEFT" -> filter;
                    default -> null;
                };
        Integer joinedHours = "NEW24".equals(filter) ? 24 : null;
        Boolean whitelisted = "WL".equals(filter) ? Boolean.TRUE : null;
        ChatMemberPage fetched =
                memberDirectoryPort.listMembers(
                        new MemberDirectoryFilter(
                                chat.id(),
                                status,
                                null,
                                whitelisted,
                                joinedHours,
                                null,
                                null,
                                100));
        List<ChatMemberSummary> all = fetched.items();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int p = Math.max(0, Math.min(page, totalPages - 1));
        String cid = shortId(chat.id());
        String heading =
                "WL".equals(filter)
                        ? "✅ Oq ro'yxat — " + chat.title() + " (" + all.size() + " ta)"
                        : "👥 Barcha a'zolar — " + chat.title() + " (" + all.size() + " ta)";

        StringBuilder sb = new StringBuilder(heading + "\n");
        if (fetched.nextCursor() != null) {
            sb.append("Jami bazada: ")
                    .append(fetched.stats().totalMembers())
                    .append(" ta — qolganlarini 🔍 Qidirish bilan toping.\n");
        }
        if (totalPages > 1) {
            sb.append("Sahifa ").append(p + 1).append('/').append(totalPages).append('\n');
        }
        sb.append('\n');

        List<List<NoticeButton>> rows = new ArrayList<>();
        if (!"WL".equals(filter)) {
            rows.add(
                    List.of(
                            cb(mark("Barchasi", "ALL".equals(filter)), "mem:" + cid + ":ALL:0"),
                            cb(mark("Faol", "ACTIVE".equals(filter)), "mem:" + cid + ":ACTIVE:0"),
                            cb(
                                    mark("24 soat", "NEW24".equals(filter)),
                                    "mem:" + cid + ":NEW24:0")));
            rows.add(
                    List.of(
                            cb(
                                    mark("Cheklangan", "RESTRICTED".equals(filter)),
                                    "mem:" + cid + ":RESTRICTED:0"),
                            cb(
                                    mark("Bloklangan", "KICKED".equals(filter)),
                                    "mem:" + cid + ":KICKED:0"),
                            cb(mark("Chiqqan", "LEFT".equals(filter)), "mem:" + cid + ":LEFT:0")));
            rows.add(List.of(cb("🔍 Qidirish (ism / @username / ID)", "qmem:" + cid)));
        }

        if (all.isEmpty()) {
            sb.append(
                    "WL".equals(filter)
                            ? "Hozircha oq ro'yxat bo'sh."
                            : "Bu filtrda a'zolar topilmadi.");
        } else {
            int start = p * PAGE_SIZE;
            int end = Math.min(all.size(), start + PAGE_SIZE);
            String fromTag = "WL".equals(filter) ? ":w" : "";
            for (int i = start; i < end; i++) {
                ChatMemberSummary m = all.get(i);
                String who = formatDisplayName(m);
                String statusText = statusUz(m.membershipStatus());
                String riskSuffix =
                        m.riskLevel() != null && !"LOW".equalsIgnoreCase(m.riskLevel())
                                ? " · " + riskUz(m.riskLevel())
                                : "";
                sb.append(i + 1)
                        .append(". ")
                        .append(who)
                        .append(" — ")
                        .append(statusText)
                        .append(" · ")
                        .append(m.messageCount())
                        .append("\u00A0xabar")
                        .append(riskSuffix)
                        .append("\n   ID: ")
                        .append(m.telegramUserId())
                        .append('\n');
                rows.add(
                        List.of(
                                cb(
                                        statusEmoji(m.membershipStatus()) + " " + truncate(who, 24),
                                        "d:" + cid + ":" + m.telegramUserId() + fromTag)));
            }
        }
        if (totalPages > 1) {
            List<NoticeButton> pager = new ArrayList<>();
            if (p > 0) {
                pager.add(cb("⬅️ Oldingi", "mem:" + cid + ":" + filter + ":" + (p - 1)));
            }
            if (p + 1 < totalPages) {
                pager.add(cb("Keyingi ➡️", "mem:" + cid + ":" + filter + ":" + (p + 1)));
            }
            rows.add(pager);
        }
        rows.add(List.of(cb("⬅️ Bosh menyu", "h:" + cid)));
        return new View(sb.toString().trim(), rows);
    }

    private View buildSearchResultsView(UUID monitoredChatId, String query) {
        String cid = shortId(monitoredChatId);
        ChatMemberPage found =
                memberDirectoryPort.listMembers(
                        new MemberDirectoryFilter(
                                monitoredChatId, null, null, null, null, query.trim(), null, 10));
        StringBuilder sb =
                new StringBuilder(
                        "🔍 Qidiruv natijasi: \""
                                + truncate(query.trim(), 32)
                                + "\" ("
                                + found.items().size()
                                + " ta)\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (found.items().isEmpty()) {
            sb.append("Mos a'zo topilmadi.");
        } else {
            int i = 1;
            for (ChatMemberSummary m : found.items()) {
                String who = formatDisplayName(m);
                sb.append(i++)
                        .append(". ")
                        .append(who)
                        .append(" — ")
                        .append(statusUz(m.membershipStatus()))
                        .append(" · ")
                        .append(m.messageCount())
                        .append("\u00A0xabar\n   ID: ")
                        .append(m.telegramUserId())
                        .append('\n');
                rows.add(
                        List.of(
                                cb(
                                        statusEmoji(m.membershipStatus()) + " " + truncate(who, 24),
                                        "d:" + cid + ":" + m.telegramUserId())));
            }
        }
        rows.add(
                List.of(
                        cb("🔍 Yana qidirish", "qmem:" + cid),
                        cb("⬅️ A'zolar", "mem:" + cid + ":ALL:0")));
        return new View(sb.toString().trim(), rows);
    }

    private View buildSuspectsView(MonitoredChat chat, String level, int page) {
        String apiLevel = "ALL".equals(level) ? null : level;
        SuspiciousMemberPage fetched =
                detectionQueryPort.listSuspiciousMembersForChat(chat.id(), apiLevel, null, 100);
        List<SuspiciousMemberSummary> all = fetched.items();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int p = Math.max(0, Math.min(page, totalPages - 1));
        String cid = shortId(chat.id());

        StringBuilder sb =
                new StringBuilder(
                        "🚨 Shubhali a'zolar — " + chat.title() + " (" + all.size() + " ta)\n");
        if (totalPages > 1) {
            sb.append("Sahifa ").append(p + 1).append('/').append(totalPages).append('\n');
        }
        sb.append('\n');
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb(mark("Barchasi", "ALL".equals(level)), "sus:" + cid + ":ALL:0"),
                        cb(
                                mark("🔴 Juda xavfli", "CRITICAL".equals(level)),
                                "sus:" + cid + ":CRITICAL:0")));
        rows.add(
                List.of(
                        cb(mark("🟠 Xavfli", "HIGH".equals(level)), "sus:" + cid + ":HIGH:0"),
                        cb(
                                mark("🔵 O'rtacha", "MEDIUM".equals(level)),
                                "sus:" + cid + ":MEDIUM:0")));
        if (all.isEmpty()) {
            sb.append("Bu filtrda shubhali profillar topilmadi.");
        } else {
            int start = p * PAGE_SIZE;
            int end = Math.min(all.size(), start + PAGE_SIZE);
            for (int i = start; i < end; i++) {
                SuspiciousMemberSummary m = all.get(i);
                String who = formatSuspectName(m);
                sb.append(i + 1)
                        .append(". ")
                        .append(riskEmoji(m.riskLevel()))
                        .append(' ')
                        .append(who)
                        .append(" — ")
                        .append(riskUz(m.riskLevel()))
                        .append(" (")
                        .append(m.riskScore())
                        .append(" ball)\n   ID: ")
                        .append(m.telegramUserId())
                        .append('\n');
                rows.add(
                        List.of(
                                cb(
                                        riskEmoji(m.riskLevel())
                                                + " "
                                                + truncate(who, 20)
                                                + " · "
                                                + m.riskScore(),
                                        "d:" + cid + ":" + m.telegramUserId() + ":s")));
            }
        }
        if (totalPages > 1) {
            List<NoticeButton> pager = new ArrayList<>();
            if (p > 0) {
                pager.add(cb("⬅️ Oldingi", "sus:" + cid + ":" + level + ":" + (p - 1)));
            }
            if (p + 1 < totalPages) {
                pager.add(cb("Keyingi ➡️", "sus:" + cid + ":" + level + ":" + (p + 1)));
            }
            rows.add(pager);
        }
        rows.add(List.of(cb("⬅️ Bosh menyu", "h:" + cid)));
        return new View(sb.toString().trim(), rows);
    }

    private View buildMemberDetailView(
            MonitoredChat chat, long tgId, boolean canWrite, String fromView) {
        String cid = shortId(chat.id());
        Optional<ChatMemberSummary> summaryOpt =
                memberDirectoryPort.findMemberInChat(chat.id(), tgId);
        if (summaryOpt.isEmpty()) {
            return new View(
                    "A'zo ushbu guruhda topilmadi (ID: " + tgId + ").",
                    List.of(
                            List.of(
                                    cb(
                                            "s".equals(fromView)
                                                    ? "⬅️ Shubhali a'zolar"
                                                    : "⬅️ A'zolar",
                                            "s".equals(fromView)
                                                    ? "sus:" + cid + ":ALL:0"
                                                    : "mem:" + cid + ":ALL:0"))));
        }
        ChatMemberSummary m = summaryOpt.get();
        Optional<SuspiciousMemberDetail> detOpt =
                detectionQueryPort.getMemberDetailForChat(chat.id(), tgId);
        List<MemberNote> notes = memberDirectoryPort.listNotes(chat.id(), m.memberId(), 3);

        String displayTitle = formatDisplayName(m);
        String photoText =
                Boolean.TRUE.equals(m.hasProfilePhoto())
                        ? "Bor"
                        : (Boolean.FALSE.equals(m.hasProfilePhoto()) ? "Yo'q" : "Noma'lum");
        StringBuilder sb = new StringBuilder();
        sb.append("👤 ").append(displayTitle).append('\n');
        sb.append("🆔 ID: ").append(m.telegramUserId()).append('\n');
        sb.append("🔗 Username: ")
                .append(m.currentUsername() != null ? "@" + m.currentUsername() : "yo'q");
        if (detOpt.isPresent()
                && detOpt.get().previousUsernames() != null
                && !detOpt.get().previousUsernames().isEmpty()) {
            sb.append(" (avvalgi: @")
                    .append(
                            String.join(
                                    ", @",
                                    detOpt.get().previousUsernames().stream().limit(3).toList()))
                    .append(')');
        }
        sb.append('\n');
        sb.append("📌 Holat: ")
                .append(statusUz(m.membershipStatus()))
                .append(m.whitelisted() ? " · ✅ Oq ro'yxatda" : "")
                .append("\n📷 Profil rasmi: ")
                .append(photoText)
                .append(" · 💬 Xabarlar: ")
                .append(m.messageCount())
                .append('\n');
        if (m.joinedAt() != null) {
            sb.append("📅 Qo'shilgan: ").append(SHORT_DT.format(m.joinedAt())).append('\n');
        }
        if (m.lastSeenAt() != null) {
            sb.append("🕒 Oxirgi faollik: ").append(SHORT_DT.format(m.lastSeenAt())).append('\n');
        }
        if (m.bio() != null && !m.bio().isBlank()) {
            sb.append("ℹ️ Bio: ").append(truncate(m.bio(), 140)).append('\n');
        }
        if (m.mutedUntil() != null) {
            sb.append("🔇 Cheklov tugashi: ").append(SHORT_DT.format(m.mutedUntil())).append('\n');
        }
        if (m.riskLevel() != null) {
            sb.append("🚨 Xavf darajasi: ")
                    .append(riskUz(m.riskLevel()))
                    .append(" (")
                    .append(m.riskScore() != null ? m.riskScore() : 0)
                    .append("/100)\n");
        } else {
            sb.append("🚨 Xavf darajasi: Xavfsiz (0/100)\n");
        }
        if (detOpt.isPresent() && !detOpt.get().evidences().isEmpty()) {
            sb.append("\n🔎 Sabablar:\n");
            for (EvidenceView ev : detOpt.get().evidences().stream().limit(3).toList()) {
                sb.append("• ").append(ev.summary()).append('\n');
            }
        }
        if (!notes.isEmpty()) {
            sb.append("\n📝 Izohlar:\n");
            for (MemberNote n : notes) {
                sb.append("• ")
                        .append(n.authorDisplayName())
                        .append(": ")
                        .append(truncate(n.noteText(), 80))
                        .append('\n');
            }
        }

        List<List<NoticeButton>> rows = new ArrayList<>();
        if (canWrite) {
            if ("KICKED".equalsIgnoreCase(m.membershipStatus())) {
                rows.add(List.of(cb("🔓 Blokdan ochish", "a:" + cid + ":U:" + tgId)));
            } else {
                rows.add(
                        List.of(
                                cb("🚫 Bloklash", "a:" + cid + ":B:" + tgId),
                                cb("👢 Chiqarish", "a:" + cid + ":K:" + tgId)));
                if ("RESTRICTED".equalsIgnoreCase(m.membershipStatus())) {
                    rows.add(List.of(cb("🔊 Ruxsat berish", "a:" + cid + ":UM:" + tgId)));
                } else {
                    rows.add(
                            List.of(
                                    cb("🔇 1 soat", "a:" + cid + ":M1:" + tgId),
                                    cb("🔇 24 soat", "a:" + cid + ":M24:" + tgId),
                                    cb("🔇 7 kun", "a:" + cid + ":M168:" + tgId)));
                }
            }
            NoticeButton wlBtn =
                    m.whitelisted()
                            ? cb("➖ Oq ro'yxatdan chiqarish", "a:" + cid + ":UF:" + tgId)
                            : cb("✅ Oq ro'yxat", "a:" + cid + ":F:" + tgId);
            rows.add(
                    List.of(
                            cb("👁 Kuzatish", "a:" + cid + ":W:" + tgId),
                            wlBtn,
                            cb("📝 Izoh", "nt:" + cid + ":" + tgId)));
        }
        NoticeButton backBtn =
                switch (fromView != null ? fromView : "mem") {
                    case "s" -> cb("⬅️ Shubhali a'zolar", "sus:" + cid + ":ALL:0");
                    case "w" -> cb("⬅️ Oq ro'yxat", "wl:" + cid + ":0");
                    default -> cb("⬅️ A'zolar", "mem:" + cid + ":ALL:0");
                };
        rows.add(List.of(backBtn, cb("🏠 Bosh menyu", "h:" + cid)));
        return new View(sb.toString().trim(), rows);
    }

    private View buildStatsView(MonitoredChat chat, int days) {
        int d = (days == 1 || days == 30) ? days : 7;
        Instant now = clock.instant();
        DetectionStats s =
                detectionQueryPort.getStatsForChat(chat.id(), now.minus(Duration.ofDays(d)), now);
        ChatMemberStats ms = memberDirectoryPort.getMemberStats(chat.id());
        String cid = shortId(chat.id());
        String text =
                String.format(
                        Locale.ROOT,
                        "📊 %s — %s hisobot:\n\n"
                                + "• A'zolar: %d jami · %d faol · +%d (24 soat)\n"
                                + "• Cheklangan: %d · Bloklangan: %d · Chiqqan: %d\n"
                                + "• Ogohlantirishlar: %d (Juda xavfli: %d, Xavfli: %d)\n"
                                + "• Bloklash qarorlari: %d · Xato deb belgilangan: %d (%.1f%%)",
                        chat.title(),
                        d == 1 ? "24 soatlik" : d + " kunlik",
                        ms.totalMembers(),
                        ms.activeMembers(),
                        ms.joinedLast24h(),
                        ms.mutedMembers(),
                        ms.bannedMembers(),
                        ms.leftMembers(),
                        s.alertsTotal(),
                        s.criticalAlerts(),
                        s.highAlerts(),
                        s.bansCount(),
                        s.falsePositivesCount(),
                        s.falsePositiveRate() * 100.0);
        return new View(
                text,
                List.of(
                        List.of(
                                cb(mark("24 soat", d == 1), "st:" + cid + ":1"),
                                cb(mark("7 kun", d == 7), "st:" + cid + ":7"),
                                cb(mark("30 kun", d == 30), "st:" + cid + ":30")),
                        List.of(cb("⬅️ Bosh menyu", "h:" + cid))));
    }

    private View buildDigestView(MonitoredChat chat) {
        SuspiciousMemberPage med =
                detectionQueryPort.listSuspiciousMembersForChat(chat.id(), "MEDIUM", null, 10);
        String cid = shortId(chat.id());
        StringBuilder sb = new StringBuilder("📋 Kunlik hisobot — " + chat.title() + "\n\n");
        if (med.items().isEmpty()) {
            sb.append("Oxirgi 24 soatda o'rtacha xavfli yangi holatlar yo'q.");
        } else {
            for (SuspiciousMemberSummary m : med.items()) {
                String who = formatSuspectName(m);
                sb.append("• ").append(who).append(" — ").append(m.riskScore()).append(" ball\n");
            }
        }
        return new View(
                sb.toString().trim(),
                List.of(
                        List.of(cb("📊 Statistika", "st:" + cid + ":7")),
                        List.of(cb("⬅️ Bosh menyu", "h:" + cid))));
    }

    private View buildSourcesView(MonitoredChat chat) {
        List<ExternalSourceView> list = externalSourcesUseCase.listForChat(chat.id());
        String cid = shortId(chat.id());
        StringBuilder sb =
                new StringBuilder(
                        "📡 Kuzatilayotgan manbalar — "
                                + chat.title()
                                + " ("
                                + list.size()
                                + ")\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (list.isEmpty()) {
            sb.append("Hozircha bu guruh uchun qo'shimcha manba qo'shilmagan.");
        } else {
            for (ExternalSourceView s : list.stream().limit(8).toList()) {
                boolean active = "ACTIVE".equalsIgnoreCase(s.status());
                String sid = shortId(s.id());
                sb.append("• ")
                        .append(active ? "🟢 " : "⏸ ")
                        .append(s.title())
                        .append(" (")
                        .append(active ? "Faol" : "To'xtatilgan")
                        .append(")\n");
                if (s.monitoredChatId() != null && s.monitoredChatId().equals(chat.id())) {
                    rows.add(
                            List.of(
                                    cb(
                                            (active ? "⏸ " : "▶️ ") + truncate(s.title(), 16),
                                            "stog:" + cid + ":" + sid),
                                    cb("🗑 O'chirish", "sdel:" + cid + ":" + sid)));
                }
            }
        }
        rows.add(List.of(cb("➕ Manba qo'shish", "src:" + cid + ":add")));
        rows.add(List.of(cb("⬅️ Bosh menyu", "h:" + cid)));
        return new View(sb.toString().trim(), rows);
    }

    private Optional<ExternalSourceView> findTenantSource(UUID monitoredChatId, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return externalSourcesUseCase.listForChat(monitoredChatId).stream()
                .filter(
                        s ->
                                s.monitoredChatId() != null
                                        && s.monitoredChatId().equals(monitoredChatId)
                                        && s.id().toString().startsWith(lower))
                .findFirst();
    }

    private View buildWebLoginView(long userId, ClientRoleType role, UUID chatId) {
        return buildWebLoginView(userId, role, chatId, false);
    }

    private View buildWebLoginView(
            long userId, ClientRoleType role, UUID chatId, boolean previewMode) {
        IssuedCode issued = authService.issueOneTimeCode(userId, role.name());
        String base = properties.telegram().adminPanelBaseUrl();
        boolean isHttps = isPublicHttps(base);
        String addrLine =
                isHttps
                        ? "\nManzil: " + base.trim()
                        : (base != null && !base.isBlank()
                                ? "\nManzil: "
                                        + base.trim()
                                        + "\nℹ️ Xavfsiz domen ulangach ochish tugmasi chiqadi."
                                : "\nManzil: /admin/");
        String previewLine =
                previewMode
                        ? "\nℹ️ Sinov rejimi: Web panelda ko'rish uchun OWNER sifatida guruhga"
                                + " o'zingizni mijoz qilib biriktiring."
                        : "";
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (isHttps) {
            rows.add(List.of(NoticeButton.link("🌐 Web Panelni ochish", base.trim())));
        }
        rows.add(
                List.of(
                        cb("🔑 Yangi kod", "web:" + shortId(chatId)),
                        cb("⬅️ Bosh menyu", "h:" + shortId(chatId))));
        return new View(
                "🌐 Web Boshqaruv Paneli — 1 martalik kod\n\n"
                        + "Kod: "
                        + issued.code()
                        + "\nRol: "
                        + roleUz(role)
                        + "\nAmal qilish muddati: "
                        + properties.ops().loginCodeTtlMinutes()
                        + " daqiqa"
                        + addrLine
                        + previewLine,
                rows);
    }

    private List<MonitoredChat> listActiveChats() {
        if (monitoredChatPort == null) {
            return List.of();
        }
        return monitoredChatPort.listByStatus(
                uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE);
    }

    private ClientChatRole syntheticPreviewRole(
            UUID chatId, long ownerUserId, ClientRoleType role) {
        Instant now = clock.instant();
        return new ClientChatRole(
                UUID.nameUUIDFromBytes(
                        ("preview:" + chatId + ":" + ownerUserId + ":" + role.name())
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                chatId,
                ownerUserId,
                null,
                null,
                role,
                uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus.ACTIVE,
                ownerUserId,
                null,
                now,
                now,
                0L);
    }

    private static View withPreviewBanner(
            View view, ClientRoleType role, NoticeButton roleSwitchButton) {
        String banner = "🧪 Ko‘rish rejimi: " + roleUz(role) + "\n\n";
        return withRoleSwitch(new View(banner + view.text(), view.buttons()), roleSwitchButton);
    }

    private static View withRoleSwitch(View view, NoticeButton roleSwitchButton) {
        if (roleSwitchButton == null) {
            return view;
        }
        List<List<NoticeButton>> rows = new ArrayList<>(view.buttons());
        rows.add(List.of(roleSwitchButton));
        return new View(view.text(), rows);
    }

    private BotLanguage languageOf(long userId) {
        if (userPreferenceRepository == null || userId <= 0L) {
            return BotLanguage.UZL;
        }
        return userPreferenceRepository.findLanguage(userId).orElse(BotLanguage.UZL);
    }

    private View localizeView(long userId, View view) {
        BotLanguage lang = languageOf(userId);
        if (lang == BotLanguage.UZL || view == null) {
            return view;
        }
        String locText = BotTextCatalog.localizeText(view.text(), lang);
        List<List<NoticeButton>> locRows = new ArrayList<>(view.buttons().size());
        for (List<NoticeButton> row : view.buttons()) {
            List<NoticeButton> locRow = new ArrayList<>(row.size());
            for (NoticeButton b : row) {
                String label = BotTextCatalog.localizeButton(b.text(), lang);
                if (b.url() != null) {
                    locRow.add(NoticeButton.link(label, b.url()));
                } else {
                    locRow.add(NoticeButton.callback(label, b.callbackData()));
                }
            }
            locRows.add(locRow);
        }
        return new View(locText, locRows);
    }

    private void render(TelegramCallbackReceivedEvent event, View view) {
        View localized = localizeView(event.fromTelegramUserId(), view);
        notificationPort.editChatMessage(
                event.chatId(), event.messageId(), localized.text(), localized.buttons());
    }

    private NoticeButton cb(String label, String payload) {
        return NoticeButton.callback(label, callbackTokens.signAdminCallback(CLIENT_HUB, payload));
    }

    private void setPrompt(long userId, PromptKind kind, UUID chatId, long targetUserId) {
        prompts.put(
                userId,
                new ClientPrompt(kind, chatId, targetUserId, clock.instant().plus(PROMPT_TTL)));
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    private static String mark(String label, boolean active) {
        return active ? "• " + label + " •" : label;
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s != null ? s : "";
        }
        return s.substring(0, Math.max(1, max - 1)) + "…";
    }

    private static String describeCode(String code) {
        return switch (code) {
            case "B" -> "🚫 Bloklash";
            case "U" -> "🔓 Blokdan ochish";
            case "M1" -> "🔇 Yozishni cheklash (1 soat)";
            case "M24" -> "🔇 Yozishni cheklash (24 soat)";
            case "M168" -> "🔇 Yozishni cheklash (7 kun)";
            case "UM" -> "🔊 Ruxsat berish";
            case "K" -> "👢 Chiqarib yuborish";
            default -> code;
        };
    }

    static String formatSuspectName(SuspiciousMemberSummary m) {
        if (m.currentUsername() != null && !m.currentUsername().isBlank()) {
            return "@" + m.currentUsername();
        }
        String name = m.firstName() != null ? m.firstName().trim() : "";
        boolean hasReadable = name.codePoints().anyMatch(Character::isLetterOrDigit);
        if (!hasReadable) {
            return "Nomsiz (ID " + m.telegramUserId() + ")";
        }
        return name;
    }

    static String formatDisplayName(ChatMemberSummary m) {
        if (m.currentUsername() != null && !m.currentUsername().isBlank()) {
            return "@" + m.currentUsername();
        }
        String name =
                ((m.firstName() != null ? m.firstName() : "")
                                + " "
                                + (m.lastName() != null ? m.lastName() : ""))
                        .trim();
        boolean hasReadable = name.codePoints().anyMatch(cp -> Character.isLetterOrDigit(cp));
        if (!hasReadable) {
            return "Nomsiz (ID " + m.telegramUserId() + ")";
        }
        return name;
    }

    static String statusUz(String status) {
        if (status == null) {
            return "Noma'lum";
        }
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "MEMBER" -> "Faol";
            case "LEFT" -> "Chiqib ketgan";
            case "RESTRICTED" -> "Cheklangan";
            case "KICKED" -> "Bloklangan";
            case "ADMINISTRATOR", "ADMIN", "CREATOR" -> "👑 Admin";
            default -> "Noma'lum";
        };
    }

    private static String statusEmoji(String status) {
        if (status == null) {
            return "⚪";
        }
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "MEMBER" -> "🟢";
            case "LEFT" -> "↩️";
            case "RESTRICTED" -> "🔇";
            case "KICKED" -> "🚫";
            case "ADMINISTRATOR", "ADMIN", "CREATOR" -> "👑";
            default -> "⚪";
        };
    }

    static String riskUz(String level) {
        if (level == null) {
            return "Xavfsiz";
        }
        return switch (level.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> "Juda xavfli";
            case "HIGH" -> "Xavfli";
            case "MEDIUM" -> "O'rtacha";
            default -> "Xavfsiz";
        };
    }

    private static String riskEmoji(String level) {
        if (level == null) {
            return "⚪";
        }
        return switch (level.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> "🔴";
            case "HIGH" -> "🟠";
            case "MEDIUM" -> "🔵";
            default -> "⚪";
        };
    }

    static String roleUz(ClientRoleType role) {
        return role == ClientRoleType.CLIENT_ADMIN ? "Boshqaruvchi" : "Kuzatuvchi";
    }

    static String chatTypeUz(String type) {
        if ("CHANNEL".equalsIgnoreCase(type)) {
            return "Kanal";
        }
        return "Guruh";
    }

    private static boolean isPublicHttps(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return false;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return !host.equals("localhost")
                    && !host.endsWith(".local")
                    && !host.endsWith(".internal")
                    && !host.startsWith("127.");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static Long tryParseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private record View(String text, List<List<NoticeButton>> buttons) {}

    private record ClientPrompt(
            PromptKind kind, UUID monitoredChatId, long targetUserId, Instant expiresAt) {}

    private enum PromptKind {
        ADD_NOTE,
        ADD_SOURCE,
        SET_ALERT_CHAT,
        SEARCH_MEMBERS,
        INSPECT_AD
    }

    private String roleOptLabel(UUID chatId, long userId) {
        return authorizationService
                .findEffectiveClientRole(chatId, userId)
                .map(r -> r.role().name())
                .orElse("CLIENT_VIEWER");
    }
}
