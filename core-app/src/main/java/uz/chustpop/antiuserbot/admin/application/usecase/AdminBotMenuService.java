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
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase.VersionedDetectionSettings;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.AuthRelayResult;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.WorkerControlStatus;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.EvidenceView;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberDetail;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberSummary;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort.ModerationDecisionView;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.AdminCallback;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;

/**
 * Interactive button-driven Telegram Bot UI (Hub, submenus, in-place message editing, onboarding,
 * and multi-step prompts) for PosbonOnlineBot. All callback tokens are HMAC-signed (<= 64 bytes).
 */
@Service
public class AdminBotMenuService {

    static final char MENU_HOME = 'M';
    static final char MENU_GROUP = 'G';
    static final char MENU_SOURCES = 'S';
    static final char MENU_SUSPECTS = 'R';
    static final char MENU_STATS = 'T';
    static final char MENU_WHITELIST = 'W';
    static final char MENU_TDLIB = 'D';
    static final char MENU_PANEL = 'P';
    static final char MENU_SETTINGS = 'C';
    static final char MENU_HELP = 'H';
    static final char MENU_TENANTS = 'O';
    static final char PUBLIC_INFO = 'I';
    static final char PROMPT_CANCEL = 'Q';

    private static final Logger log = LoggerFactory.getLogger(AdminBotMenuService.class);
    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(TASHKENT_ZONE);
    private static final Duration PROMPT_TTL = Duration.ofMinutes(5);
    private static final int PAGE_SIZE = 5;
    private static final String DEFAULT_BOT_USERNAME = "PosbonOnlineBot";

    private final AdminNotificationPort notificationPort;
    private final ManageExternalSourcesUseCase externalSourcesUseCase;
    private final MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase;
    private final DetectionQueryPort detectionQueryPort;
    private final ManageWhitelistUseCase whitelistUseCase;
    private final MemberQueryPort memberQueryPort;
    private final MonitoredGroupControlService groupControl;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final MonitoredChatPort monitoredChatPort;
    private final ManageClientRolesService clientRolesService;
    private final DetectionSettingsProvider settingsProvider;
    private final TelegramPublicChatLookupPort publicChatLookupPort;
    private final WorkerControlPort workerControlPort;
    private final AdminAuthService authService;
    private final ExecuteModerationDecisionUseCase moderationUseCase;
    private final ModerationHistoryQueryPort moderationHistoryQueryPort;
    private final ManageDetectionSettingsUseCase detectionSettingsUseCase;
    private final GroupAccessPort groupAccessPort;
    private final CallbackTokenService callbackTokens;
    private final RecordAdminActionUseCase auditUseCase;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    private final Map<PromptKey, PendingPrompt> pendingPrompts = new ConcurrentHashMap<>();

    public AdminBotMenuService(
            AdminNotificationPort notificationPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase,
            DetectionQueryPort detectionQueryPort,
            ManageWhitelistUseCase whitelistUseCase,
            MemberQueryPort memberQueryPort,
            MonitoredGroupControlService groupControl,
            MonitoredGroupProvider monitoredGroupProvider,
            MonitoredChatPort monitoredChatPort,
            ManageClientRolesService clientRolesService,
            DetectionSettingsProvider settingsProvider,
            TelegramPublicChatLookupPort publicChatLookupPort,
            WorkerControlPort workerControlPort,
            AdminAuthService authService,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ModerationHistoryQueryPort moderationHistoryQueryPort,
            ManageDetectionSettingsUseCase detectionSettingsUseCase,
            GroupAccessPort groupAccessPort,
            CallbackTokenService callbackTokens,
            RecordAdminActionUseCase auditUseCase,
            AntiUserbotProperties properties,
            Clock clock) {
        this.notificationPort = notificationPort;
        this.externalSourcesUseCase = externalSourcesUseCase;
        this.workerHeartbeatUseCase = workerHeartbeatUseCase;
        this.detectionQueryPort = detectionQueryPort;
        this.whitelistUseCase = whitelistUseCase;
        this.memberQueryPort = memberQueryPort;
        this.groupControl = groupControl;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.monitoredChatPort = monitoredChatPort;
        this.clientRolesService = clientRolesService;
        this.settingsProvider = settingsProvider;
        this.publicChatLookupPort = publicChatLookupPort;
        this.workerControlPort = workerControlPort;
        this.authService = authService;
        this.moderationUseCase = moderationUseCase;
        this.moderationHistoryQueryPort = moderationHistoryQueryPort;
        this.detectionSettingsUseCase = detectionSettingsUseCase;
        this.groupAccessPort = groupAccessPort;
        this.callbackTokens = callbackTokens;
        this.auditUseCase = auditUseCase;
        this.properties = properties;
        this.clock = clock;
    }

    /** Sends the main Admin Hub card with inline navigation buttons. */
    public void sendAdminHub(long actorId) {
        View view = buildAdminHubView(actorId);
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /**
     * Sends the monitored group status card with inline action buttons (used by {@code /group}).
     */
    public void sendGroupCard() {
        View view = buildGroupView();
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the external sources card with inline buttons (used by {@code /sources}). */
    public void sendSourcesCard() {
        View view = buildSourcesListView(0);
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the suspicious members card with inline filter buttons (used by {@code /suspects}). */
    public void sendSuspectsCard() {
        View view = buildSuspectsListView("ALL", 0);
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the 7-day statistics card with range switch buttons (used by {@code /stats}). */
    public void sendStatsCard() {
        View view = buildStatsView(7);
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the 24-hour MEDIUM digest card with inline buttons (used by {@code /digest}). */
    public void sendDigestCard() {
        View view = buildDigestView();
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the public welcome & onboarding card for non-admin users in private chat. */
    public void sendPublicWelcome(long chatId) {
        View view = buildPublicWelcomeView();
        notificationPort.sendToChat(chatId, view.text(), view.buttons());
    }

    /** Handles public onboarding info callbacks ({@code I}) in private chats without admin data. */
    public boolean handlePublicCallback(TelegramCallbackReceivedEvent event, AdminCallback cb) {
        if (cb.action() != PUBLIC_INFO) {
            return false;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        View view =
                "how".equals(cb.payload()) ? buildPublicHowItWorksView() : buildPublicWelcomeView();
        notificationPort.editChatMessage(
                event.chatId(), event.messageId(), view.text(), view.buttons());
        return true;
    }

    /** Handles admin menu callbacks inside the authorized admin chat. Returns true if handled. */
    public boolean handleMenuCallback(TelegramCallbackReceivedEvent event, AdminCallback cb) {
        return switch (cb.action()) {
            case MENU_HOME -> {
                clearPrompt(event.chatId(), event.fromTelegramUserId());
                notificationPort.answerCallback(event.callbackQueryId(), "Yangilandi", false);
                renderEdited(event, buildAdminHubView(event.fromTelegramUserId()));
                yield true;
            }
            case MENU_GROUP -> {
                handleGroupMenu(event, cb.payload());
                yield true;
            }
            case MENU_SOURCES -> {
                handleSourcesMenu(event, cb.payload());
                yield true;
            }
            case MENU_SUSPECTS -> {
                handleSuspectsMenu(event, cb.payload());
                yield true;
            }
            case MENU_STATS -> {
                handleStatsMenu(event, cb.payload());
                yield true;
            }
            case MENU_WHITELIST -> {
                handleWhitelistMenu(event, cb.payload());
                yield true;
            }
            case MENU_TDLIB -> {
                handleTdlibMenu(event, cb.payload());
                yield true;
            }
            case MENU_PANEL -> {
                handlePanelMenu(event, cb.payload());
                yield true;
            }
            case MENU_SETTINGS -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                renderEdited(event, buildSettingsView());
                yield true;
            }
            case MENU_HELP -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                renderEdited(event, buildHelpView());
                yield true;
            }
            case MENU_TENANTS -> {
                handleTenantsMenu(event, cb.payload());
                yield true;
            }
            case PROMPT_CANCEL -> {
                clearPrompt(event.chatId(), event.fromTelegramUserId());
                notificationPort.answerCallback(event.callbackQueryId(), "Bekor qilindi", false);
                renderEdited(event, buildAdminHubView(event.fromTelegramUserId()));
                yield true;
            }
            default -> false;
        };
    }

    /** Clears any active multi-step input prompt for this admin. */
    public boolean cancelPrompt(long chatId, long actorId) {
        return pendingPrompts.remove(new PromptKey(chatId, actorId)) != null;
    }

    /**
     * Consumes a plain-text reply or forwarded group/channel message if this admin has an active
     * prompt. Returns true if consumed.
     */
    public boolean handlePendingInput(AdminChatCommandEvent event) {
        PromptKey key = new PromptKey(event.chatId(), event.actorTelegramUserId());
        PendingPrompt prompt = pendingPrompts.get(key);
        if (prompt == null) {
            return false;
        }
        if (clock.instant().isAfter(prompt.expiresAt())) {
            pendingPrompts.remove(key);
            return false;
        }
        pendingPrompts.remove(key);
        String text = event.text() != null ? event.text().trim() : "";

        switch (prompt.kind()) {
            case SET_GROUP -> handleSetGroupInput(event, text);
            case ADD_SOURCE -> handleAddSourceInput(event, text);
            case WHITELIST_ADD -> handleWhitelistAddInput(event, text);
            case WHITELIST_REMOVE -> handleWhitelistRemoveInput(event, text);
            case TDLIB_CODE -> handleTdlibSecretInput(event, text, true);
            case TDLIB_PASSWORD -> handleTdlibSecretInput(event, text, false);
        }
        return true;
    }

    // =========================================================================
    // View Builders
    // =========================================================================

    private View buildAdminHubView(long actorId) {
        Optional<LinkedGroup> groupOpt = monitoredGroupProvider.linkedGroup();
        String groupLine =
                groupOpt.map(
                                g ->
                                        "🛡 Guruh: "
                                                + (g.title() != null
                                                        ? g.title()
                                                        : String.valueOf(g.chatId()))
                                                + " ("
                                                + g.chatId()
                                                + ")\n"
                                                + "🔑 Bot huquqi: "
                                                + groupControl.shortRightsSummary())
                        .orElse("🛡 Kuzatilayotgan guruh: ULANMAGAN");

        String workerLine = formatWorkerLine();
        int activeSources = externalSourcesUseCase.listActive().size();
        OutboxSnapshot outbox = notificationPort.outboxSnapshot();
        Instant now = clock.instant();
        DetectionStats stats24h = detectionQueryPort.getStats(now.minus(Duration.ofHours(24)), now);
        DetectionStats stats7d = detectionQueryPort.getStats(now.minus(Duration.ofDays(7)), now);

        String text =
                "🛡 PosbonOnlineBot (Anti-Userbot) — Boshqaruv Markazi\n"
                        + "Admin ID: "
                        + actorId
                        + " | Rejim: "
                        + (properties.telegram().pollingEnabled() ? "POLLING" : "WEBHOOK")
                        + "\n\n"
                        + groupLine
                        + "\n📡 Tashqi faol manbalar: "
                        + activeSources
                        + " ta\n"
                        + "🔌 "
                        + workerLine
                        + "\n📬 Outbox navbat: "
                        + outbox.pending()
                        + " kutilmoqda / "
                        + outbox.failedLast24h()
                        + " xato (24s)\n\n"
                        + "📊 24 soat: "
                        + stats24h.alertsTotal()
                        + " alert ("
                        + stats24h.criticalAlerts()
                        + " CRIT, "
                        + stats24h.highAlerts()
                        + " HIGH) · "
                        + stats24h.bansCount()
                        + " BAN\n"
                        + "📈 7 kun: "
                        + stats7d.alertsTotal()
                        + " alert · "
                        + stats7d.bansCount()
                        + " BAN · "
                        + stats7d.falsePositivesCount()
                        + " Xato\n\n"
                        + "Bo'limni tanlang:";

        boolean isOwner = settingsProvider.configuredOwnerTelegramIds().contains(actorId);
        int pendingCount =
                (isOwner && monitoredChatPort != null)
                        ? monitoredChatPort
                                .listByStatus(MonitoredChatStatus.PENDING_APPROVAL)
                                .size()
                        : 0;
        List<List<NoticeButton>> buttons = new ArrayList<>();
        if (isOwner && monitoredChatPort != null) {
            buttons.add(
                    List.of(
                            cb("📥 So'rovlar (" + pendingCount + ")", MENU_TENANTS, "pend"),
                            cb("👥 Guruhlar va Mijozlar", MENU_TENANTS, "chats")));
        }
        buttons.add(
                List.of(
                        cb("🛡 Kuzatilayotgan guruh", MENU_GROUP, "view"),
                        cb("📡 Tashqi manbalar", MENU_SOURCES, "list:0")));
        buttons.add(
                List.of(
                        cb("🚨 Shubhali a'zolar", MENU_SUSPECTS, "list:ALL:0"),
                        cb("📊 Statistika", MENU_STATS, "stats:7")));
        buttons.add(
                List.of(
                        cb("📋 24s Digest", MENU_STATS, "digest"),
                        cb("✅ Oq ro'yxat", MENU_WHITELIST, "view")));
        buttons.add(
                List.of(
                        cb("🔌 TDLib holati", MENU_TDLIB, "status"),
                        cb("🌐 Web Admin Panel", MENU_PANEL, "menu")));
        buttons.add(
                List.of(
                        cb("⚙️ Sozlamalar", MENU_SETTINGS, "view"),
                        cb("❓ Yo'riqnoma", MENU_HELP, "admin"),
                        cb("🔄 Yangilash", MENU_HOME, "home")));
        return new View(text, buttons);
    }

    private View buildPublicWelcomeView() {
        String botUsername = groupAccessPort.botUsername().orElse(DEFAULT_BOT_USERNAME);
        String text =
                "🛡 PosbonOnlineBot — Guruh va Kanallar Himoyachisi\n\n"
                        + "Bu bot Telegram guruh va kanallaringizda e'lon o'g'irlaydigan"
                        + " userbotlar, tezkor nusxalovchilar va shubhali akkauntlarni"
                        + " dalillar bilan aniqlaydi.\n\n"
                        + "• Guruhga yozmaydi va xabar o'chirmaydi\n"
                        + "• Oddiy foydalanuvchilarga xalaqit bermaydi\n"
                        + "• Hech qachon avtomatik ban qilmaydi — qarorni faqat admin qabul qiladi\n\n"
                        + "Ulanish bosqichlari:\n"
                        + "1) Pastdagi tugma orqali botni guruh/kanalingizga \"Ban users\" huquqi"
                        + " bilan Admin qiling.\n"
                        + "2) Bot egasi admin chatda kuzatuvni bir bosishda tasdiqlaydi.\n\n"
                        + "ℹ️ Admin buyruqlari faqat vakolatli guruh ma'murlari uchun.";

        List<List<NoticeButton>> buttons =
                List.of(
                        List.of(
                                NoticeButton.link(
                                        "➕ Guruhga qo'shish",
                                        "https://t.me/"
                                                + botUsername
                                                + "?startgroup=true&admin=restrict_members"),
                                NoticeButton.link(
                                        "➕ Kanalga qo'shish",
                                        "https://t.me/"
                                                + botUsername
                                                + "?startchannel=true&admin=restrict_members")),
                        List.of(cb("ℹ️ Qanday ishlaydi?", PUBLIC_INFO, "how")));
        return new View(text, buttons);
    }

    private View buildPublicHowItWorksView() {
        String botUsername = groupAccessPort.botUsername().orElse(DEFAULT_BOT_USERNAME);
        String text =
                "ℹ️ PosbonOnlineBot qanday ishlaydi?\n\n"
                        + "1️⃣ Passiv kuzatuv: bot guruhdagi e'lonlar barmoq izini (SimHash va"
                        + " shifrlangan telefon imzosi) saqlaydi, lekin guruhga hech narsa"
                        + " yozmaydi.\n"
                        + "2️⃣ Dalil yig'ish: e'lon boshqa guruh/kanalga soniyalar ichida"
                        + " ko'chirilsa (A1/A3), ommaviy kirish to'lqini (B1) yoki shubhali"
                        + " profil havolasi (C1/C2) aniqlansa, xavf baholanadi.\n"
                        + "3️⃣ Admin tasdig'i: faqat yuqori aniqlikdagi dalillar bilan admin"
                        + " chatiga xabar yuboriladi — BAN, Kuzatish yoki Xato qarorini admin"
                        + " o'zi tanlaydi.\n"
                        + "4️⃣ Maxfiylik: telefon raqamlari shifrlanadi va loglarda maskalanadi.";

        List<List<NoticeButton>> buttons =
                List.of(
                        List.of(
                                NoticeButton.link(
                                        "➕ Guruhga qo'shish",
                                        "https://t.me/"
                                                + botUsername
                                                + "?startgroup=true&admin=restrict_members")),
                        List.of(cb("⬅️ Orqaga", PUBLIC_INFO, "back")));
        return new View(text, buttons);
    }

    // =========================================================================
    // Submenu Handlers
    // =========================================================================

    private void handleGroupMenu(TelegramCallbackReceivedEvent event, String payload) {
        switch (payload) {
            case "add" -> {
                setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.SET_GROUP);
                notificationPort.answerCallback(event.callbackQueryId(), "Guruhni yuboring", false);
                renderEdited(
                        event,
                        new View(
                                "🛡 Kuzatiladigan guruhni ulash / almashtirish\n\n"
                                        + "Quyidagilardan birini shu chatga yuboring:\n"
                                        + "• Guruhning @username manzili (masalan: @chust_toshkent_pop)\n"
                                        + "• Raqamli Chat ID (masalan: -1001234567890)\n"
                                        + "• Yoki o'sha guruhdan istalgan xabarni shu chatga forward qiling\n\n"
                                        + "Eslatma: bot avval o'sha guruhda \"Ban users\" huquqli Admin bo'lishi shart.",
                                List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "cancel")))));
            }
            case "unlink" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                groupControl.requestUnlink();
            }
            default -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                renderEdited(event, buildGroupView());
            }
        }
    }

    private View buildGroupView() {
        boolean linked = monitoredGroupProvider.linkedGroup().isPresent();
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb(
                                linked ? "🔄 Guruhni almashtirish" : "➕ Guruhni ulash",
                                MENU_GROUP,
                                "add")));
        if (linked) {
            rows.add(List.of(cb("🔌 Kuzatuvni to'xtatish", MENU_GROUP, "unlink")));
        }
        rows.add(navFooter(MENU_GROUP, "view"));
        return new View(groupControl.formatGroupDetails(false), rows);
    }

    private void handleSourcesMenu(TelegramCallbackReceivedEvent event, String payload) {
        if ("add".equals(payload)) {
            setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.ADD_SOURCE);
            notificationPort.answerCallback(event.callbackQueryId(), "Manbani yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "📡 Yangi tashqi manba qo'shish\n\n"
                                    + "Quyidagilardan birini shu chatga yuboring:\n"
                                    + "• Ommaviy @username (masalan: @chust_taxi Chust Taksi)\n"
                                    + "• Raqamli Chat ID (masalan: -1001234567890 Nomi)\n"
                                    + "• Yoki o'sha kanal/guruhdan xabar forward qiling",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "cancel")))));
            return;
        }
        if (payload.startsWith("tog:")) {
            String prefix = payload.substring(4);
            Optional<ExternalSourceView> found = findSourceByPrefix(prefix);
            if (found.isEmpty()) {
                notificationPort.answerCallback(event.callbackQueryId(), "Manba topilmadi", true);
                return;
            }
            ExternalSourceView src = found.get();
            String nextStatus = "ACTIVE".equals(src.status()) ? "PAUSED" : "ACTIVE";
            if ("ACTIVE".equals(nextStatus)
                    && monitoredGroupProvider.isMonitored(src.telegramChatId())) {
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        "Bu asosiy guruh, uni tashqi manba qilib yoqib bo'lmaydi",
                        true);
                return;
            }
            externalSourcesUseCase.updateStatus(src.id(), nextStatus, Optional.of(src.version()));
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    "ACTIVE".equals(nextStatus) ? "Manba yoqildi" : "Manba to'xtatildi",
                    false);
            renderEdited(event, buildSourcesListView(0));
            return;
        }
        if (payload.startsWith("del:")) {
            String prefix = payload.substring(4);
            Optional<ExternalSourceView> found = findSourceByPrefix(prefix);
            if (found.isEmpty()) {
                notificationPort.answerCallback(event.callbackQueryId(), "Manba topilmadi", true);
                return;
            }
            ExternalSourceView src = found.get();
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(
                    event,
                    new View(
                            "🗑 Tashqi manbani o'chirishni tasdiqlang:\n\n"
                                    + "Nomi: "
                                    + src.title()
                                    + "\nChat ID: "
                                    + src.telegramChatId()
                                    + (src.username() != null
                                            ? "\nUsername: @" + src.username()
                                            : "")
                                    + "\n\nBu manba kuzatuvdan olib tashlanadi.",
                            List.of(
                                    List.of(
                                            cb("✅ Ha, o'chirish", MENU_SOURCES, "delok:" + prefix),
                                            cb("❌ Bekor qilish", MENU_SOURCES, "list:0")))));
            return;
        }
        if (payload.startsWith("delok:")) {
            String prefix = payload.substring(6);
            Optional<ExternalSourceView> found = findSourceByPrefix(prefix);
            if (found.isEmpty()) {
                notificationPort.answerCallback(event.callbackQueryId(), "Manba topilmadi", true);
                return;
            }
            ExternalSourceView src = found.get();
            externalSourcesUseCase.remove(src.id(), Optional.of(src.version()));
            notificationPort.answerCallback(event.callbackQueryId(), "Manba o'chirildi", false);
            renderEdited(event, buildSourcesListView(0));
            return;
        }
        int page = parseTailInt(payload, 0);
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildSourcesListView(page));
    }

    private View buildSourcesListView(int requestedPage) {
        List<ExternalSourceView> all = externalSourcesUseCase.listAll();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));

        StringBuilder sb =
                new StringBuilder("📡 Tashqi kuzatiladigan manbalar (" + all.size() + " ta)");
        if (totalPages > 1) {
            sb.append(" — sahifa ").append(page + 1).append('/').append(totalPages);
        }
        sb.append("\n\n");

        List<List<NoticeButton>> rows = new ArrayList<>();
        if (all.isEmpty()) {
            sb.append("Hozircha tashqi manba qo'shilmagan.\n");
            sb.append("Pastdagi tugma orqali raqobatchi guruh yoki kanallarni qo'shing.");
        } else {
            int start = page * PAGE_SIZE;
            int end = Math.min(all.size(), start + PAGE_SIZE);
            for (int i = start; i < end; i++) {
                ExternalSourceView src = all.get(i);
                boolean active = "ACTIVE".equals(src.status());
                String shortId = src.id().toString().substring(0, 8);
                sb.append(i + 1)
                        .append(") ")
                        .append(active ? "🟢 " : "⏸ ")
                        .append(src.title())
                        .append(src.username() != null ? " (@" + src.username() + ")" : "")
                        .append("\n   ID: ")
                        .append(src.telegramChatId())
                        .append(" · ")
                        .append(src.sourceType())
                        .append('\n');

                String label = truncateLabel(src.title(), 18);
                rows.add(
                        List.of(
                                cb((active ? "⏸ " : "▶️ ") + label, MENU_SOURCES, "tog:" + shortId),
                                cb("🗑 O'chirish", MENU_SOURCES, "del:" + shortId)));
            }
        }

        if (totalPages > 1) {
            List<NoticeButton> pager = new ArrayList<>();
            if (page > 0) {
                pager.add(cb("⬅️ Oldingi", MENU_SOURCES, "list:" + (page - 1)));
            }
            if (page + 1 < totalPages) {
                pager.add(cb("Keyingi ➡️", MENU_SOURCES, "list:" + (page + 1)));
            }
            if (!pager.isEmpty()) {
                rows.add(pager);
            }
        }
        rows.add(List.of(cb("➕ Yangi manba qo'shish", MENU_SOURCES, "add")));
        rows.add(navFooter(MENU_SOURCES, "list:" + page));
        return new View(sb.toString().trim(), rows);
    }

    private void handleSuspectsMenu(TelegramCallbackReceivedEvent event, String payload) {
        if (payload.startsWith("det:")) {
            Long tgId = tryParseLong(payload.substring(4));
            if (tgId == null) {
                notificationPort.answerCallback(event.callbackQueryId(), "Noto'g'ri ID", true);
                return;
            }
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(event, buildMemberDetailView(tgId));
            return;
        }
        if (payload.startsWith("act:")) {
            // act:<B|U|W|F>:<tgId>
            String[] seg = payload.split(":");
            if (seg.length != 3) {
                return;
            }
            DecisionAction action = decodeDecision(seg[1]);
            Long tgId = tryParseLong(seg[2]);
            if (action == null || tgId == null) {
                return;
            }
            if (action == DecisionAction.BAN || action == DecisionAction.UNBAN) {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                String warn =
                        action == DecisionAction.BAN
                                ? "🚫 BAN tasdiqlansinmi?\n\nTelegram ID: "
                                        + tgId
                                        + "\nA'zo kuzatilayotgan guruhdan chiqariladi (24 soat ichida UNBAN mumkin)."
                                : "🔓 UNBAN tasdiqlansinmi?\n\nTelegram ID: "
                                        + tgId
                                        + "\nA'zoning ban cheklovi bekor qilinadi.";
                renderEdited(
                        event,
                        new View(
                                warn,
                                List.of(
                                        List.of(
                                                cb(
                                                        action == DecisionAction.BAN
                                                                ? "✅ Ha, BAN qilish"
                                                                : "✅ Ha, UNBAN qilish",
                                                        MENU_SUSPECTS,
                                                        "ok:" + seg[1] + ":" + tgId),
                                                cb(
                                                        "❌ Bekor qilish",
                                                        MENU_SUSPECTS,
                                                        "det:" + tgId)))));
                return;
            }
            executeMenuModeration(event, action, tgId);
            return;
        }
        if (payload.startsWith("ok:")) {
            String[] seg = payload.split(":");
            if (seg.length != 3) {
                return;
            }
            DecisionAction action = decodeDecision(seg[1]);
            Long tgId = tryParseLong(seg[2]);
            if (action != null && tgId != null) {
                executeMenuModeration(event, action, tgId);
            }
            return;
        }

        // list:<ALL|CRITICAL|HIGH|MEDIUM>:<page>
        String[] seg = payload.split(":");
        String levelKey = seg.length >= 2 ? seg[1] : "ALL";
        int page = seg.length >= 3 ? parseIntOrDefault(seg[2], 0) : 0;
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildSuspectsListView(levelKey, page));
    }

    private void executeMenuModeration(
            TelegramCallbackReceivedEvent event, DecisionAction action, long tgId) {
        String actor =
                event.fromUsername() != null && !event.fromUsername().isBlank()
                        ? "@" + event.fromUsername()
                        : String.valueOf(event.fromTelegramUserId());
        try {
            DecisionResult res =
                    moderationUseCase.execute(
                            new ModerationCommand(
                                    tgId,
                                    null,
                                    action,
                                    event.fromTelegramUserId(),
                                    actor,
                                    "TELEGRAM_ADMIN",
                                    "Telegram Bot menyusi orqali",
                                    false));
            notificationPort.answerCallback(event.callbackQueryId(), res.message(), !res.applied());
        } catch (RuntimeException ex) {
            log.warn("Menu moderation failed for {}: {}", tgId, LogSanitizer.describe(ex));
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Qaror bajarilmadi: " + ex.getMessage(), true);
        }
        renderEdited(event, buildMemberDetailView(tgId));
    }

    private View buildSuspectsListView(String levelKey, int requestedPage) {
        String apiLevel =
                "ALL".equalsIgnoreCase(levelKey) ? null : levelKey.toUpperCase(Locale.ROOT);
        SuspiciousMemberPage fetched = detectionQueryPort.listSuspiciousMembers(apiLevel, null, 50);
        List<SuspiciousMemberSummary> all = fetched.items();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));

        StringBuilder sb =
                new StringBuilder("🚨 Shubhali a'zolar")
                        .append(apiLevel != null ? " [" + apiLevel + "]" : "")
                        .append(" (")
                        .append(all.size())
                        .append(" ta)");
        if (totalPages > 1) {
            sb.append(" — sahifa ").append(page + 1).append('/').append(totalPages);
        }
        sb.append("\n\n");

        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb(
                                markActive("Barchasi", "ALL".equalsIgnoreCase(levelKey)),
                                MENU_SUSPECTS,
                                "list:ALL:0"),
                        cb(
                                markActive("🔴 CRIT", "CRITICAL".equalsIgnoreCase(levelKey)),
                                MENU_SUSPECTS,
                                "list:CRITICAL:0"),
                        cb(
                                markActive("🟠 HIGH", "HIGH".equalsIgnoreCase(levelKey)),
                                MENU_SUSPECTS,
                                "list:HIGH:0"),
                        cb(
                                markActive("🔵 MED", "MEDIUM".equalsIgnoreCase(levelKey)),
                                MENU_SUSPECTS,
                                "list:MEDIUM:0")));

        if (all.isEmpty()) {
            sb.append("Bu filtrda shubhali profillar topilmadi.");
        } else {
            int start = page * PAGE_SIZE;
            int end = Math.min(all.size(), start + PAGE_SIZE);
            for (int i = start; i < end; i++) {
                SuspiciousMemberSummary m = all.get(i);
                String who =
                        m.currentUsername() != null
                                ? "@" + m.currentUsername()
                                : (m.firstName() != null
                                        ? m.firstName()
                                        : "ID " + m.telegramUserId());
                sb.append(i + 1)
                        .append(") ")
                        .append(riskBadge(m.riskLevel()))
                        .append(" ")
                        .append(m.riskLevel())
                        .append(" (")
                        .append(m.riskScore())
                        .append(") · ")
                        .append(who)
                        .append(" [")
                        .append(m.membershipStatus())
                        .append("]\n   ID: ")
                        .append(m.telegramUserId())
                        .append(" · ")
                        .append(SHORT_DT.format(m.assessedAt()))
                        .append('\n');

                rows.add(
                        List.of(
                                cb(
                                        riskBadge(m.riskLevel())
                                                + " "
                                                + truncateLabel(who, 22)
                                                + " ("
                                                + m.riskScore()
                                                + ")",
                                        MENU_SUSPECTS,
                                        "det:" + m.telegramUserId())));
            }
        }

        if (totalPages > 1) {
            List<NoticeButton> pager = new ArrayList<>();
            if (page > 0) {
                pager.add(cb("⬅️ Oldingi", MENU_SUSPECTS, "list:" + levelKey + ":" + (page - 1)));
            }
            if (page + 1 < totalPages) {
                pager.add(cb("Keyingi ➡️", MENU_SUSPECTS, "list:" + levelKey + ":" + (page + 1)));
            }
            if (!pager.isEmpty()) {
                rows.add(pager);
            }
        }
        rows.add(navFooter(MENU_SUSPECTS, "list:" + levelKey + ":" + page));
        return new View(sb.toString().trim(), rows);
    }

    private View buildMemberDetailView(long telegramUserId) {
        Optional<SuspiciousMemberDetail> opt = detectionQueryPort.getMemberDetail(telegramUserId);
        if (opt.isEmpty()) {
            return new View(
                    "A'zo topilmadi (Telegram ID: " + telegramUserId + ").",
                    List.of(List.of(cb("⬅️ Shubhali a'zolar", MENU_SUSPECTS, "list:ALL:0"))));
        }
        SuspiciousMemberDetail m = opt.get();
        List<ModerationDecisionView> decisions =
                moderationHistoryQueryPort.findDecisionsForMember(m.memberId());
        boolean isBanned =
                decisions.stream().anyMatch(ModerationDecisionView::activeBan)
                        || "KICKED".equalsIgnoreCase(m.membershipStatus());

        String fullName =
                ((m.firstName() != null ? m.firstName() : "")
                                + " "
                                + (m.lastName() != null ? m.lastName() : ""))
                        .trim();
        String photoText =
                Boolean.TRUE.equals(m.hasProfilePhoto())
                        ? "Bor"
                        : (Boolean.FALSE.equals(m.hasProfilePhoto()) ? "Yo'q" : "Noma'lum");

        StringBuilder sb = new StringBuilder();
        if (m.currentRisk() != null) {
            sb.append(riskBadge(m.currentRisk().riskLevel()))
                    .append(" Risk: ")
                    .append(m.currentRisk().riskLevel())
                    .append(" (")
                    .append(m.currentRisk().riskScore())
                    .append("/100)\n");
        }
        sb.append("👤 Ism: ").append(fullName.isEmpty() ? "(noma'lum)" : fullName).append('\n');
        sb.append("🆔 Telegram ID: ").append(m.telegramUserId()).append('\n');
        sb.append("🔗 Username: ")
                .append(m.currentUsername() != null ? "@" + m.currentUsername() : "(yo'q)");
        if (m.previousUsernames() != null && !m.previousUsernames().isEmpty()) {
            sb.append(" | Avvalgi: @")
                    .append(String.join(", @", m.previousUsernames().stream().limit(3).toList()));
        }
        sb.append('\n');
        sb.append("📷 Profil rasmi: ")
                .append(photoText)
                .append(" | Holat: ")
                .append(m.membershipStatus())
                .append('\n');
        if (m.joinedAt() != null) {
            sb.append("📅 Qo'shilgan: ").append(SHORT_DT.format(m.joinedAt())).append('\n');
        }
        if (m.bio() != null && !m.bio().isBlank()) {
            sb.append("📝 Bio: ").append(truncateLabel(m.bio(), 140)).append('\n');
        }

        sb.append("\n🔎 Oxirgi dalillar (").append(m.evidences().size()).append("):\n");
        if (m.evidences().isEmpty()) {
            sb.append("— Dalil yo'q\n");
        } else {
            for (EvidenceView ev : m.evidences().stream().limit(4).toList()) {
                sb.append("• [")
                        .append(ev.signalCode())
                        .append("] ")
                        .append(SHORT_DT.format(ev.occurredAt()))
                        .append(": ")
                        .append(ev.summary());
                if (ev.externalLink() != null && !ev.externalLink().isBlank()) {
                    sb.append(" (").append(ev.externalLink()).append(")");
                }
                sb.append('\n');
            }
        }

        if (!decisions.isEmpty()) {
            sb.append("\n⚖️ Oxirgi qarorlar:\n");
            for (ModerationDecisionView d : decisions.stream().limit(3).toList()) {
                sb.append("• ")
                        .append(d.decisionType())
                        .append(" — ")
                        .append(d.decidedByActor() != null ? d.decidedByActor() : "Admin")
                        .append(" (")
                        .append(SHORT_DT.format(d.decidedAt()))
                        .append(")\n");
            }
        }

        List<List<NoticeButton>> rows = new ArrayList<>();
        if (isBanned) {
            rows.add(
                    List.of(
                            cb(
                                    "🔓 Bandan chiqarish (UNBAN)",
                                    MENU_SUSPECTS,
                                    "act:U:" + m.telegramUserId())));
        } else {
            rows.add(
                    List.of(
                            cb("🚫 BAN", MENU_SUSPECTS, "act:B:" + m.telegramUserId()),
                            cb("👁 Kuzatish 7k", MENU_SUSPECTS, "act:W:" + m.telegramUserId()),
                            cb("✅ Xato", MENU_SUSPECTS, "act:F:" + m.telegramUserId())));
        }
        memberPanelUrl(m.telegramUserId())
                .ifPresent(
                        url -> rows.add(List.of(NoticeButton.link("🌐 Web Panelda ochish", url))));
        rows.add(
                List.of(
                        cb("⬅️ Ro'yxat", MENU_SUSPECTS, "list:ALL:0"),
                        cb("🏠 Bosh menyu", MENU_HOME, "home")));
        return new View(sb.toString().trim(), rows);
    }

    private void handleStatsMenu(TelegramCallbackReceivedEvent event, String payload) {
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        if ("digest".equals(payload)) {
            renderEdited(event, buildDigestView());
            return;
        }
        int days = parseTailInt(payload, 7);
        if (days != 1 && days != 7 && days != 30) {
            days = 7;
        }
        renderEdited(event, buildStatsView(days));
    }

    private View buildDigestView() {
        String text =
                notificationPort
                        .digestText()
                        .orElse("📋 Oxirgi 24 soatda MEDIUM xavfli yangi holatlar yo'q.");
        return new View(
                text,
                List.of(
                        List.of(cb("📊 Statistika", MENU_STATS, "stats:7")),
                        navFooter(MENU_STATS, "digest")));
    }

    private View buildStatsView(int days) {
        Instant now = clock.instant();
        DetectionStats stats = detectionQueryPort.getStats(now.minus(Duration.ofDays(days)), now);
        OutboxSnapshot outbox = notificationPort.outboxSnapshot();
        int activeSources = externalSourcesUseCase.listActive().size();
        String rangeLabel = days == 1 ? "24 soatlik" : days + " kunlik";

        String text =
                String.format(
                        Locale.ROOT,
                        "📊 %s statistika:\n\n"
                                + "• Jami alertlar: %d\n"
                                + "• 🔴 CRITICAL: %d | 🟠 HIGH: %d\n"
                                + "• 🚫 BAN: %d | ✅ Xato (FP): %d (%.1f%%)\n"
                                + "• 📡 Faol tashqi manbalar: %d ta\n"
                                + "• 📬 Outbox: %d pending · %d processing · %d xato (24s)",
                        rangeLabel,
                        stats.alertsTotal(),
                        stats.criticalAlerts(),
                        stats.highAlerts(),
                        stats.bansCount(),
                        stats.falsePositivesCount(),
                        stats.falsePositiveRate() * 100.0,
                        activeSources,
                        outbox.pending(),
                        outbox.processing(),
                        outbox.failedLast24h());

        return new View(
                text,
                List.of(
                        List.of(
                                cb(markActive("24 soat", days == 1), MENU_STATS, "stats:1"),
                                cb(markActive("7 kun", days == 7), MENU_STATS, "stats:7"),
                                cb(markActive("30 kun", days == 30), MENU_STATS, "stats:30")),
                        List.of(cb("📋 24s Digest", MENU_STATS, "digest")),
                        navFooter(MENU_STATS, "stats:" + days)));
    }

    private void handleWhitelistMenu(TelegramCallbackReceivedEvent event, String payload) {
        switch (payload) {
            case "add" -> {
                setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.WHITELIST_ADD);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Foydalanuvchini yuboring", false);
                renderEdited(
                        event,
                        new View(
                                "✅ Oq ro'yxatga qo'shish\n\n"
                                        + "Foydalanuvchining Telegram ID si yoki @username'ini (va"
                                        + " ixtiyoriy sababini) yuboring.\n"
                                        + "Masalan: 123456789 Doimiy haydovchi\n"
                                        + "Yoki: @ali_driver",
                                List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "cancel")))));
            }
            case "rem" -> {
                setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.WHITELIST_REMOVE);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Foydalanuvchini yuboring", false);
                renderEdited(
                        event,
                        new View(
                                "➖ Oq ro'yxatdan chiqarish\n\n"
                                        + "Foydalanuvchining Telegram ID si yoki @username'ini yuboring.",
                                List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "cancel")))));
            }
            default -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                renderEdited(
                        event,
                        new View(
                                "✅ Oq ro'yxat (Whitelist)\n\n"
                                        + "Oq ro'yxatdagi foydalanuvchilar uchun B/C signallari"
                                        + " bostiriladi; faqat yangi A1/A3 dalillari ogohlantirish"
                                        + " chiqaradi.",
                                List.of(
                                        List.of(
                                                cb("➕ Qo'shish", MENU_WHITELIST, "add"),
                                                cb("➖ Chiqarish", MENU_WHITELIST, "rem")),
                                        navFooter(MENU_WHITELIST, "view"))));
            }
        }
    }

    private void handleTdlibMenu(TelegramCallbackReceivedEvent event, String payload) {
        switch (payload) {
            case "code" -> {
                setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.TDLIB_CODE);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "OTP kodni yuboring", false);
                renderEdited(
                        event,
                        new View(
                                "🔑 TDLib Telegram OTP kodini yuboring (masalan: 12345).\n\n"
                                        + "Xavfsizlik: yuborgan xabaringiz darhol o'chiriladi va"
                                        + " audit/loglarga yozilmaydi.",
                                List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "cancel")))));
            }
            case "pass" -> {
                setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.TDLIB_PASSWORD);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "2FA parolni yuboring", false);
                renderEdited(
                        event,
                        new View(
                                "🔐 TDLib 2FA parolini yuboring.\n\n"
                                        + "Xavfsizlik: yuborgan xabaringiz darhol o'chiriladi va"
                                        + " audit/loglarga yozilmaydi.",
                                List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "cancel")))));
            }
            default -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                renderEdited(
                        event,
                        new View(
                                "🔌 TDLib Passiv Kuzatuv Worker\n\n"
                                        + formatWorkerLine()
                                        + "\nFaol manbalar: "
                                        + externalSourcesUseCase.listActive().size()
                                        + " ta\n\n"
                                        + "Agar worker `AUTH_REQUIRED` holatida bo'lsa, pastdagi"
                                        + " tugmalar orqali OTP yoki 2FA parolni kiriting.",
                                List.of(
                                        List.of(
                                                cb("🔑 OTP kod kiritish", MENU_TDLIB, "code"),
                                                cb("🔐 2FA parol kiritish", MENU_TDLIB, "pass")),
                                        navFooter(MENU_TDLIB, "status"))));
            }
        }
    }

    private void handlePanelMenu(TelegramCallbackReceivedEvent event, String payload) {
        boolean isOwner =
                settingsProvider.configuredOwnerTelegramIds().contains(event.fromTelegramUserId());
        if ("admin".equals(payload) || "owner".equals(payload)) {
            boolean requestedOwner = "owner".equals(payload);
            if (requestedOwner && !isOwner) {
                auditMenuEvent(
                        event,
                        "UNAUTHORIZED_OWNER_LOGIN_ATTEMPT",
                        Map.of(
                                "source",
                                "BOT_MENU",
                                "requestedRole",
                                "OWNER",
                                "outcome",
                                "DENIED"));
                log.warn(
                        "Rejected OWNER menu login code request from non-owner telegramUserId={}",
                        event.fromTelegramUserId());
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        "Ruxsat yo'q: OWNER kodi faqat bot egasiga beriladi",
                        true);
                return;
            }
            String role = requestedOwner ? "OWNER" : "ADMIN";
            try {
                IssuedCode issued = authService.issueOneTimeCode(event.fromTelegramUserId(), role);
                auditMenuEvent(
                        event,
                        "BOT_COMMAND",
                        Map.of("command", "menu:web_login", "argument", role, "outcome", "OK"));
                notificationPort.answerCallback(
                        event.callbackQueryId(), role + " kirish kodi yaratildi", false);
                List<List<NoticeButton>> rows = new ArrayList<>();
                panelBaseUrl()
                        .ifPresent(
                                url ->
                                        rows.add(
                                                List.of(
                                                        NoticeButton.link(
                                                                "🌐 Web Panelni ochish", url))));
                rows.add(
                        List.of(
                                cb("🔑 Yangi kod", MENU_PANEL, payload),
                                cb("⬅️ Bosh menyu", MENU_HOME, "home")));
                renderEdited(
                        event,
                        new View(
                                "🌐 Web Admin Panel — 1 martalik kirish kodi\n\n"
                                        + "Kod: "
                                        + issued.code()
                                        + "\nRol: "
                                        + issued.role()
                                        + "\nAmal qilish muddati: "
                                        + properties.ops().loginCodeTtlMinutes()
                                        + " daqiqa"
                                        + formatPanelAddressBlock(),
                                rows));
            } catch (RuntimeException ex) {
                log.warn("Menu web login failed: {}", LogSanitizer.describe(ex));
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        "Kod yaratilmadi: JWT_HMAC_SECRET_BASE64 ni tekshiring",
                        true);
            }
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (isOwner) {
            rows.add(
                    List.of(
                            cb("🔑 ADMIN kirish kodi", MENU_PANEL, "admin"),
                            cb("👑 OWNER kodi (Audit)", MENU_PANEL, "owner")));
        } else {
            rows.add(List.of(cb("🔑 ADMIN kirish kodi", MENU_PANEL, "admin")));
        }
        panelBaseUrl()
                .ifPresent(url -> rows.add(List.of(NoticeButton.link("🌐 Panelni ochish", url))));
        rows.add(List.of(cb("⬅️ Bosh menyu", MENU_HOME, "home")));
        renderEdited(
                event,
                new View(
                        "🌐 Web Admin Panel\n\n"
                                + "Bir bosishda "
                                + properties.ops().loginCodeTtlMinutes()
                                + " daqiqalik bir martalik kirish kodi oling:\n"
                                + "• ADMIN — kuzatuv, BAN/UNBAN, manbalar va sozlamalar"
                                + (isOwner
                                        ? "\n• OWNER — barcha imkoniyatlar + o'zgarmas Audit Log"
                                        : "")
                                + formatPanelAddressBlock(),
                        rows));
    }

    private View buildSettingsView() {
        VersionedDetectionSettings current = detectionSettingsUseCase.getSettings();
        DetectionThresholds s = current.settings();
        String text =
                String.format(
                        Locale.ROOT,
                        "⚙️ Aniqlash sozlamalari (versiya v%d)\n\n"
                                + "• SimHash minimal o'xshashlik: %.2f\n"
                                + "• Solishtirish oynasi: %d soat\n"
                                + "• A2 tezkor nusxa chegarasi: %d soniya (%d marta / 24s)\n"
                                + "• B1 kirish to'lqini: %d daqiqada kamida %d a'zo\n"
                                + "• C2 yangi profil muddati: %d soat\n\n"
                                + "Parametrlarni tahrirlash uchun Web Admin Paneldan foydalaning.",
                        current.version(),
                        s.simhashMinSimilarity(),
                        s.matchWindowHours(),
                        s.a2MaxDelaySeconds(),
                        s.a2MinCountIn24h(),
                        s.b1JoinWindowMinutes(),
                        s.b1MinWaveSize(),
                        s.c2RecentJoinHours());
        List<List<NoticeButton>> rows = new ArrayList<>();
        panelBaseUrl()
                .ifPresent(
                        url ->
                                rows.add(
                                        List.of(
                                                NoticeButton.link(
                                                        "🌐 Web Panelda tahrirlash", url))));
        rows.add(navFooter(MENU_SETTINGS, "view"));
        return new View(text, rows);
    }

    private View buildHelpView() {
        String text =
                "❓ PosbonOnlineBot — Qisqa yo'riqnoma\n\n"
                        + "Barcha amallarni /start menyusidagi tugmalar orqali bajarishingiz mumkin.\n\n"
                        + "Asosiy prinsiplar:\n"
                        + "• Bot guruhga yozmaydi va xabar o'chirmaydi.\n"
                        + "• Avtomatik BAN qilinmaydi — faqat admin tasdig'i bilan.\n"
                        + "• Har bir alertda dalillar, vaqt farqi va tashqi havola beriladi.\n\n"
                        + "Tezkor buyruqlar (zaxira):\n"
                        + "/start · /group · /set_group · /sources · /add_source\n"
                        + "/suspects · /stats · /digest · /whitelist_add · /web_login · /cancel";
        return new View(text, List.of(List.of(cb("⬅️ Bosh menyu", MENU_HOME, "home"))));
    }

    private void handleTenantsMenu(TelegramCallbackReceivedEvent event, String payload) {
        if (!settingsProvider.configuredOwnerTelegramIds().contains(event.fromTelegramUserId())
                || monitoredChatPort == null) {
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Ruxsat yo'q: faqat OWNER uchun", true);
            return;
        }
        String[] seg = payload.split(":");
        String cmd = seg[0];
        if ("pend".equals(cmd)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            List<MonitoredChat> pending =
                    monitoredChatPort.listByStatus(MonitoredChatStatus.PENDING_APPROVAL);
            StringBuilder sb =
                    new StringBuilder(
                            "📥 Kutilayotgan ulanish so'rovlari (" + pending.size() + ")\n\n");
            List<List<NoticeButton>> rows = new ArrayList<>();
            if (pending.isEmpty()) {
                sb.append("Hozircha kutilayotgan so'rovlar yo'q.");
            } else {
                for (MonitoredChat c : pending.stream().limit(5).toList()) {
                    String sid = c.id().toString().substring(0, 8);
                    sb.append("• ")
                            .append(c.title())
                            .append(" [")
                            .append(c.chatType())
                            .append("] ID: ")
                            .append(c.telegramChatId())
                            .append("\n  Qo'shgan: ")
                            .append(
                                    c.requestedByUsername() != null
                                            ? "@" + c.requestedByUsername()
                                            : String.valueOf(c.requestedByTelegramId()))
                            .append('\n');
                    rows.add(
                            List.of(
                                    NoticeButton.callback(
                                            "✅ " + truncateLabel(c.title(), 12) + " (Admin)",
                                            callbackTokens.signAdminCallback(
                                                    MonitoredChatOnboardingService.APPROVE_ACTION,
                                                    "A:" + sid)),
                                    NoticeButton.callback(
                                            "👁 Viewer",
                                            callbackTokens.signAdminCallback(
                                                    MonitoredChatOnboardingService.APPROVE_ACTION,
                                                    "V:" + sid)),
                                    NoticeButton.callback(
                                            "❌ Rad",
                                            callbackTokens.signAdminCallback(
                                                    MonitoredChatOnboardingService.APPROVE_ACTION,
                                                    "R:" + sid))));
                }
            }
            rows.add(navFooter(MENU_TENANTS, "pend"));
            renderEdited(event, new View(sb.toString().trim(), rows));
            return;
        }
        if ("tog".equals(cmd) && seg.length >= 2) {
            Optional<MonitoredChat> found =
                    monitoredChatPort.listAll().stream()
                            .filter(c -> c.id().toString().startsWith(seg[1]))
                            .findFirst();
            if (found.isPresent()) {
                MonitoredChat c = found.get();
                MonitoredChatStatus next =
                        c.isActive() ? MonitoredChatStatus.PAUSED : MonitoredChatStatus.ACTIVE;
                monitoredChatPort.changeStatus(c.id(), next, Optional.empty());
                notificationPort.answerCallback(
                        event.callbackQueryId(), c.title() + " -> " + next.name(), false);
            }
            renderEdited(event, buildTenantsListView());
            return;
        }
        if ("rev".equals(cmd) && seg.length >= 3 && clientRolesService != null) {
            Optional<MonitoredChat> chatOpt =
                    monitoredChatPort.listAll().stream()
                            .filter(c -> c.id().toString().startsWith(seg[1]))
                            .findFirst();
            if (chatOpt.isPresent()) {
                MonitoredChat chat = chatOpt.get();
                clientRolesService.listByChat(chat.id()).stream()
                        .filter(r -> r.id().toString().startsWith(seg[2]))
                        .findFirst()
                        .ifPresent(
                                r ->
                                        clientRolesService.revokeRole(
                                                chat.id(),
                                                r.id(),
                                                Optional.empty(),
                                                event.fromTelegramUserId(),
                                                event.fromUsername(),
                                                "OWNER"));
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Mijoz ruxsati bekor qilindi (REVOKE)", false);
                renderEdited(event, buildChatClientsView(chat));
                return;
            }
        }
        if ("cl".equals(cmd) && seg.length >= 2) {
            Optional<MonitoredChat> chatOpt =
                    monitoredChatPort.listAll().stream()
                            .filter(c -> c.id().toString().startsWith(seg[1]))
                            .findFirst();
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            if (chatOpt.isPresent()) {
                renderEdited(event, buildChatClientsView(chatOpt.get()));
                return;
            }
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildTenantsListView());
    }

    private View buildTenantsListView() {
        List<MonitoredChat> chats = monitoredChatPort.listAll();
        StringBuilder sb = new StringBuilder("👥 Guruhlar va Mijozlar (" + chats.size() + ")\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (chats.isEmpty()) {
            sb.append("Hozircha ro'yxatdan o'tgan guruh/kanallar yo'q.");
        } else {
            for (MonitoredChat c : chats.stream().limit(6).toList()) {
                String sid = c.id().toString().substring(0, 8);
                sb.append("• [")
                        .append(c.status())
                        .append("] ")
                        .append(c.title())
                        .append(" (")
                        .append(c.telegramChatId())
                        .append(")\n");
                rows.add(
                        List.of(
                                cb(
                                        (c.isActive() ? "⏸ " : "▶️ ")
                                                + truncateLabel(c.title(), 16),
                                        MENU_TENANTS,
                                        "tog:" + sid),
                                cb("👤 Mijozlar", MENU_TENANTS, "cl:" + sid)));
            }
        }
        rows.add(navFooter(MENU_TENANTS, "chats"));
        return new View(sb.toString().trim(), rows);
    }

    private View buildChatClientsView(MonitoredChat chat) {
        List<ClientChatRole> roles =
                clientRolesService != null ? clientRolesService.listByChat(chat.id()) : List.of();
        String cid = chat.id().toString().substring(0, 8);
        StringBuilder sb =
                new StringBuilder("👤 Mijozlar — " + chat.title() + " (" + roles.size() + ")\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (roles.isEmpty()) {
            sb.append("Mijoz biriktirilmagan. Web Admin Paneldan mijoz qo'shing.");
        } else {
            for (ClientChatRole r : roles.stream().limit(6).toList()) {
                String rid = r.id().toString().substring(0, 8);
                String who =
                        r.telegramUsername() != null
                                ? "@" + r.telegramUsername()
                                : "ID " + r.telegramUserId();
                sb.append("• [")
                        .append(r.status())
                        .append("] ")
                        .append(who)
                        .append(" — ")
                        .append(r.role())
                        .append('\n');
                if (r.status() == ClientRoleStatus.ACTIVE) {
                    rows.add(
                            List.of(
                                    cb(
                                            "🚫 REVOKE " + truncateLabel(who, 16),
                                            MENU_TENANTS,
                                            "rev:" + cid + ":" + rid)));
                }
            }
        }
        rows.add(
                List.of(
                        cb("⬅️ Guruhlar", MENU_TENANTS, "chats"),
                        cb("🏠 Bosh menyu", MENU_HOME, "home")));
        return new View(sb.toString().trim(), rows);
    }

    // =========================================================================
    // Multi-Step Prompt Input Handlers
    // =========================================================================

    private void handleSetGroupInput(AdminChatCommandEvent event, String text) {
        if (event.forwardedChatId() != null) {
            groupControl.requestGroupTarget(String.valueOf(event.forwardedChatId()));
            return;
        }
        String token = text.split("\\s+")[0];
        groupControl.requestGroupTarget(token);
    }

    private void handleAddSourceInput(AdminChatCommandEvent event, String text) {
        if (event.forwardedChatId() != null) {
            long chatId = event.forwardedChatId();
            if (monitoredGroupProvider.isMonitored(chatId)) {
                notificationPort.sendToAdminChat(
                        "Bu asosiy guruh, u allaqachon kuzatilmoqda. Tashqi manba sifatida boshqa"
                                + " guruh yoki kanal qo'shiladi.");
                return;
            }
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
            String invite =
                    event.forwardedChatUsername() != null
                            ? "https://t.me/" + event.forwardedChatUsername()
                            : null;
            ExternalSourceView saved =
                    externalSourcesUseCase.registerOrReactivate(
                            new RegisterExternalSourceCommand(
                                    chatId, event.forwardedChatUsername(), title, type, invite));
            notificationPort.sendToAdminChat(
                    "✅ Tashqi manba qo'shildi: "
                            + saved.title()
                            + " (chatId="
                            + saved.telegramChatId()
                            + ")",
                    List.of(List.of(cb("📡 Tashqi manbalar", MENU_SOURCES, "list:0"))));
            return;
        }

        String[] parts = text.split("\\s+", 2);
        String target = parts[0];
        String explicitTitle = parts.length > 1 ? parts[1].trim() : null;
        Long chatId = tryParseLong(target);
        if (chatId != null) {
            if (chatId >= 0) {
                notificationPort.sendToAdminChat(
                        "Guruh/kanal chatId manfiy son bo'lishi kerak (masalan: -1001234567890).");
                return;
            }
            if (monitoredGroupProvider.isMonitored(chatId)) {
                notificationPort.sendToAdminChat(
                        "Bu asosiy guruh, u allaqachon kuzatilmoqda. Boshqa manba kiriting.");
                return;
            }
            String title =
                    explicitTitle != null && !explicitTitle.isBlank()
                            ? explicitTitle
                            : "Manba " + chatId;
            String type = String.valueOf(chatId).startsWith("-100") ? "CHANNEL" : "GROUP";
            ExternalSourceView saved =
                    externalSourcesUseCase.registerOrReactivate(
                            new RegisterExternalSourceCommand(chatId, null, title, type, null));
            notificationPort.sendToAdminChat(
                    "✅ Tashqi manba qo'shildi: "
                            + saved.title()
                            + " ("
                            + saved.telegramChatId()
                            + ")",
                    List.of(List.of(cb("📡 Tashqi manbalar", MENU_SOURCES, "list:0"))));
            return;
        }

        Optional<PublicChatInfo> lookedUp = publicChatLookupPort.lookupPublicChat(target);
        if (lookedUp.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Ommaviy manba topilmadi ("
                            + target
                            + "). Raqamli chatId yuboring yoki o'sha kanaldan xabar forward qiling.");
            return;
        }
        PublicChatInfo info = lookedUp.get();
        if (monitoredGroupProvider.isMonitored(info.chatId())) {
            notificationPort.sendToAdminChat(
                    "Bu asosiy guruh, u allaqachon kuzatilmoqda. Boshqa manba kiriting.");
            return;
        }
        String title =
                explicitTitle != null && !explicitTitle.isBlank() ? explicitTitle : info.title();
        ExternalSourceView saved =
                externalSourcesUseCase.registerOrReactivate(
                        new RegisterExternalSourceCommand(
                                info.chatId(),
                                info.username(),
                                title,
                                info.sourceType(),
                                info.username() != null
                                        ? "https://t.me/" + info.username()
                                        : null));
        notificationPort.sendToAdminChat(
                "✅ Tashqi manba qo'shildi: " + saved.title() + " (" + saved.telegramChatId() + ")",
                List.of(List.of(cb("📡 Tashqi manbalar", MENU_SOURCES, "list:0"))));
    }

    private void handleWhitelistAddInput(AdminChatCommandEvent event, String text) {
        String[] parts = text.split("\\s+", 2);
        Optional<Long> targetId = resolveUserId(parts[0]);
        if (targetId.isEmpty()) {
            notificationPort.sendToAdminChat("Foydalanuvchi bazada topilmadi: " + parts[0]);
            return;
        }
        String reason = parts.length > 1 ? parts[1].trim() : "Admin menyusi orqali";
        String actor =
                event.actorUsername() != null
                        ? "@" + event.actorUsername()
                        : String.valueOf(event.actorTelegramUserId());
        boolean added =
                whitelistUseCase.addToWhitelist(
                        targetId.get(), event.actorTelegramUserId(), actor, reason);
        notificationPort.sendToAdminChat(
                added
                        ? "✅ Oq ro'yxatga qo'shildi: ID " + targetId.get()
                        : "A'zo bazada topilmadi: ID " + targetId.get(),
                List.of(List.of(cb("⬅️ Bosh menyu", MENU_HOME, "home"))));
    }

    private void handleWhitelistRemoveInput(AdminChatCommandEvent event, String text) {
        String target = text.split("\\s+")[0];
        Optional<Long> targetId = resolveUserId(target);
        if (targetId.isEmpty()) {
            notificationPort.sendToAdminChat("Foydalanuvchi topilmadi: " + target);
            return;
        }
        String actor =
                event.actorUsername() != null
                        ? "@" + event.actorUsername()
                        : String.valueOf(event.actorTelegramUserId());
        boolean removed =
                whitelistUseCase.removeFromWhitelist(
                        targetId.get(), event.actorTelegramUserId(), actor);
        notificationPort.sendToAdminChat(
                removed
                        ? "✅ Oq ro'yxatdan chiqarildi: ID " + targetId.get()
                        : "Faol oq ro'yxat yozuvi topilmadi: ID " + targetId.get(),
                List.of(List.of(cb("⬅️ Bosh menyu", MENU_HOME, "home"))));
    }

    private void handleTdlibSecretInput(AdminChatCommandEvent event, String secret, boolean isOtp) {
        if (event.messageId() != null) {
            notificationPort.deleteMessage(event.chatId(), event.messageId());
        }
        if (secret.isBlank()) {
            notificationPort.sendToAdminChat("Bo'sh qiymat qabul qilinmadi.");
            return;
        }
        AuthRelayResult res =
                isOtp
                        ? workerControlPort.submitCode(secret)
                        : workerControlPort.submitPassword(secret);
        String prefix = isOtp ? "TDLib OTP" : "TDLib 2FA";
        notificationPort.sendToAdminChat(
                (res.accepted() ? "✅ " + prefix + ": " : "⚠️ " + prefix + " rad etildi: ")
                        + res.message(),
                List.of(List.of(cb("🔌 TDLib holati", MENU_TDLIB, "status"))));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void renderEdited(TelegramCallbackReceivedEvent event, View view) {
        notificationPort.editChatMessage(
                event.chatId(), event.messageId(), view.text(), view.buttons());
    }

    private NoticeButton cb(String text, char action, String payload) {
        return NoticeButton.callback(text, callbackTokens.signAdminCallback(action, payload));
    }

    private List<NoticeButton> navFooter(char refreshAction, String refreshPayload) {
        return List.of(
                cb("🔄 Yangilash", refreshAction, refreshPayload),
                cb("⬅️ Bosh menyu", MENU_HOME, "home"));
    }

    private void setPrompt(long chatId, long actorId, PromptKind kind) {
        Instant now = clock.instant();
        pendingPrompts.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
        pendingPrompts.put(
                new PromptKey(chatId, actorId), new PendingPrompt(kind, now.plus(PROMPT_TTL)));
    }

    private void clearPrompt(long chatId, long actorId) {
        pendingPrompts.remove(new PromptKey(chatId, actorId));
    }

    private Optional<ExternalSourceView> findSourceByPrefix(String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return externalSourcesUseCase.listAll().stream()
                .filter(s -> s.id().toString().startsWith(lower))
                .findFirst();
    }

    private Optional<Long> resolveUserId(String arg) {
        Long numeric = tryParseLong(arg);
        if (numeric != null) {
            return Optional.of(numeric);
        }
        return memberQueryPort.findByUsername(arg).map(MemberSnapshot::telegramUserId);
    }

    private String formatWorkerLine() {
        Optional<WorkerControlStatus> liveOpt = workerControlPort.fetchStatus();
        if (liveOpt.isPresent()) {
            WorkerControlStatus s = liveOpt.get();
            return "TDLib worker: "
                    + s.status()
                    + (s.authState() != null ? " (" + s.authState() + ")" : "")
                    + (s.detail() != null && !s.detail().isBlank() ? " — " + s.detail() : "");
        }
        Optional<WorkerStatusView> dbOpt = workerHeartbeatUseCase.latestStatus();
        if (dbOpt.isPresent()) {
            WorkerStatusView w = dbOpt.get();
            return "TDLib worker ("
                    + w.workerId()
                    + "): "
                    + w.status()
                    + (w.authState() != null ? " (" + w.authState() + ")" : "")
                    + (w.detail() != null && !w.detail().isBlank() ? " — " + w.detail() : "")
                    + " [oxirgi signal: "
                    + SHORT_DT.format(w.lastHeartbeatAt())
                    + "]";
        }
        return "TDLib worker: signal hali kelmagan";
    }

    private Optional<String> panelBaseUrl() {
        String base = properties.telegram().adminPanelBaseUrl();
        return isPublicHttps(base) ? Optional.of(base.trim()) : Optional.empty();
    }

    private Optional<String> configuredPanelBaseUrl() {
        String base = properties.telegram().adminPanelBaseUrl();
        return base != null && !base.isBlank() ? Optional.of(base.trim()) : Optional.empty();
    }

    private String formatPanelAddressBlock() {
        Optional<String> https = panelBaseUrl();
        if (https.isPresent()) {
            return "\nManzil: " + https.get();
        }
        Optional<String> configured = configuredPanelBaseUrl();
        if (configured.isPresent()) {
            return "\nManzil: "
                    + configured.get()
                    + "\nℹ️ Eslatma: Telegram inline URL tugmalari uchun HTTPS domen ulang"
                    + " (ADMIN_PANEL_BASE_URL=https://...).";
        }
        return "\nManzil: /admin/";
    }

    private void auditMenuEvent(
            TelegramCallbackReceivedEvent event, String action, Map<String, Object> details) {
        try {
            auditUseCase.record(
                    new AdminAction(
                            event.fromTelegramUserId(),
                            event.fromUsername(),
                            "ADMIN",
                            action,
                            null,
                            details));
        } catch (RuntimeException ex) {
            log.error(
                    "Could not write audit entry for menu action {}: {}",
                    action,
                    LogSanitizer.describe(ex));
        }
    }

    private Optional<String> memberPanelUrl(long telegramUserId) {
        return panelBaseUrl()
                .map(
                        base ->
                                (base.endsWith("/") ? base : base + "/")
                                        + "#/members/"
                                        + telegramUserId);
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

    private static DecisionAction decodeDecision(String code) {
        return switch (code) {
            case "B" -> DecisionAction.BAN;
            case "U" -> DecisionAction.UNBAN;
            case "W" -> DecisionAction.WATCH;
            case "F" -> DecisionAction.FALSE_POSITIVE;
            default -> null;
        };
    }

    private static String riskBadge(String level) {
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

    private static String markActive(String label, boolean active) {
        return active ? "• " + label + " •" : label;
    }

    private static String truncateLabel(String text, int max) {
        if (text == null || text.length() <= max) {
            return text != null ? text : "";
        }
        return text.substring(0, Math.max(1, max - 1)) + "…";
    }

    private static int parseTailInt(String payload, int fallback) {
        int idx = payload.lastIndexOf(':');
        return idx >= 0 ? parseIntOrDefault(payload.substring(idx + 1), fallback) : fallback;
    }

    private static int parseIntOrDefault(String raw, int fallback) {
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

    private record PromptKey(long chatId, long actorId) {}

    private record PendingPrompt(PromptKind kind, Instant expiresAt) {}

    private enum PromptKind {
        SET_GROUP,
        ADD_SOURCE,
        WHITELIST_ADD,
        WHITELIST_REMOVE,
        TDLIB_CODE,
        TDLIB_PASSWORD
    }
}
