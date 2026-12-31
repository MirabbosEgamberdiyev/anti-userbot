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
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase.VersionedDetectionSettings;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.UserPreferenceRepository;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.AuthRelayResult;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.WorkerControlStatus;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.admin.domain.BotTextCatalog;
import uz.chustpop.antiuserbot.admin.domain.ClientChatRole;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleStatus;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequest;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequestStatus;
import uz.chustpop.antiuserbot.admin.domain.Subscription;
import uz.chustpop.antiuserbot.admin.domain.SubscriptionStatus;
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
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.AdminCallback;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;
import uz.chustpop.antiuserbot.shared.domain.TdlibConnectionState;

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
    static final char MENU_ANTISCRAPER = 'Z';
    static final char MENU_PREMIUM = 'E';
    static final char PUBLIC_INFO = 'I';
    static final char PROMPT_CANCEL = 'Q';
    static final char ROLE_SWITCH = 'V';
    static final char LANG_SWITCH = 'Y';

    enum PreviewRole {
        OWNER("OWNER", "👑 Platforma egasi"),
        ADMIN("ADMIN", "🛡 Yordamchi boshqaruvchi"),
        CLIENT_ADMIN("Boshqaruvchi", "💼 Boshqaruvchi"),
        CLIENT_VIEWER("Kuzatuvchi", "👁 Kuzatuvchi"),
        PUBLIC("Oddiy", "👤 Oddiy foydalanuvchi");

        final String shortLabel;
        final String fullLabel;

        PreviewRole(String shortLabel, String fullLabel) {
            this.shortLabel = shortLabel;
            this.fullLabel = fullLabel;
        }
    }

    static final String DEMO_ALERT_TEXT =
            "👁 Namuna ogohlantirish (mijozga shunday keladi)\n\n"
                    + "🔴 Xavf darajasi: Juda xavfli (85/100)\n"
                    + "👤 Akkaunt: @namuna_user (ID: 123456789)\n"
                    + "📅 Qo'shilgan: 18 daqiqa oldin · Profil rasmi: Yo'q\n\n"
                    + "🔎 Aniq dalillar:\n"
                    + "• Guruhingizdagi e'lon 7 soniya ichida boshqa guruhga ko'chirildi\n"
                    + "• Matn o'xshashligi: 96% (telefon raqam mos)\n"
                    + "• Oxirgi 24 soatda shunga o'xshash 2-holat\n\n"
                    + "⚖️ Qarorni o'zingiz qabul qilasiz:\n"
                    + "[🚫 Bloklash]  [👁 Kuzatish]  [✅ Oq ro'yxat]";

    static final String FAQ_TEXT =
            "❓ Ko'p so'raladigan savollar (FAQ)\n\n"
                    + "1️⃣ Bot shubhali akkauntlarni qanday aniqlaydi?\n"
                    + "E'lonni boshqa guruhga soniyalar ichida ko'chirish, qisqa vaqtda ommaviy"
                    + " kirish to'lqini, profilda boshqa taksi guruh/bot havolasi va bo'sh yangi"
                    + " akkauntlarni birga tahlil qiladi.\n\n"
                    + "2️⃣ Oddiy haydovchi yoki yo'lovchini adashib bloklab qo'ymaydimi?\n"
                    + "Yo'q. Bot guruhga yozmaydi, xabar o'chirmaydi va hech qachon avtomatik"
                    + " bloklamaydi — faqat dalil bilan sizga xabar beradi, qarorni o'zingiz"
                    + " qabul qilasiz.\n\n"
                    + "3️⃣ Guruhda \"Nusxa olishni taqiqlash\" bor-ku, bot nega kerak?\n"
                    + "Telegram himoyasi oddiy tugmalarni yopadi, lekin maxsus dasturli akkaunt"
                    + " baribir xabarni o'qishi mumkin. PosbonOnlineBot aynan shunday yashirin"
                    + " akkauntlarni aniqlashga yordam beradi.\n\n"
                    + "4️⃣ Guruhimiz ma'lumotlari xavfsizmi?\n"
                    + "Ha. Har bir guruh ma'lumoti alohida saqlanadi — boshqa mijoz sizning"
                    + " a'zolaringiz yoki statistikangizni umuman ko'rolmaydi. Telefon raqamlari"
                    + " shifrlanadi.\n\n"
                    + "5️⃣ Ulash tartibi va narxi qanday?\n"
                    + "Asosiy himoya va xavfsizlik tekshiruvi — bepul. 24/7 e'lon o'g'irlashni"
                    + " tutish va to'liq audit — Premium xizmat (narx guruh hajmiga qarab"
                    + " kelishiladi).";

    static final String PRICING_TEXT =
            "💎 Bepul va Premium xizmatlar\n\n"
                    + "🆓 Bepul (sinash va asosiy himoya):\n"
                    + "• 1 ta guruh ulash\n"
                    + "• Kirish/chiqish va ommaviy to'lqin nazorati\n"
                    + "• Shubhali profil va havola belgilari\n"
                    + "• Asosiy guruh xavfsizligi tekshiruvi\n\n"
                    + "⭐ Premium (to'liq himoya):\n"
                    + "• Bir nechta guruh va kanal\n"
                    + "• Raqobatchi guruhlarga e'lon o'g'irlashni 24/7 dalillar bilan tutish\n"
                    + "• To'liq Web Boshqaruv Paneli va ommaviy amallar\n"
                    + "• Yordamchi boshqaruvchilar va kuzatuvchilar\n"
                    + "• Kunlik va haftalik hisobotlar\n\n"
                    + "🔎 Buyurtma asosida audit:\n"
                    + "O'zimiz guruhingizni tekshirib, shubhali akkauntlarni aniqlab beramiz.\n\n"
                    + "ℹ️ Narx guruh hajmiga qarab kelishiladi.";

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
    private final AntiScraperService antiScraperService;
    private final UserPreferenceRepository userPreferenceRepository;
    private final PremiumSubscriptionService premiumSubscriptionService;

    private final Map<PromptKey, PendingPrompt> pendingPrompts = new ConcurrentHashMap<>();
    private final Map<Long, PreviewRole> previewRoles = new ConcurrentHashMap<>();
    private final uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter leadLimiter;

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
        this(
                notificationPort,
                externalSourcesUseCase,
                workerHeartbeatUseCase,
                detectionQueryPort,
                whitelistUseCase,
                memberQueryPort,
                groupControl,
                monitoredGroupProvider,
                monitoredChatPort,
                clientRolesService,
                settingsProvider,
                publicChatLookupPort,
                workerControlPort,
                authService,
                moderationUseCase,
                moderationHistoryQueryPort,
                detectionSettingsUseCase,
                groupAccessPort,
                callbackTokens,
                auditUseCase,
                properties,
                clock,
                null,
                null);
    }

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
            Clock clock,
            AntiScraperService antiScraperService) {
        this(
                notificationPort,
                externalSourcesUseCase,
                workerHeartbeatUseCase,
                detectionQueryPort,
                whitelistUseCase,
                memberQueryPort,
                groupControl,
                monitoredGroupProvider,
                monitoredChatPort,
                clientRolesService,
                settingsProvider,
                publicChatLookupPort,
                workerControlPort,
                authService,
                moderationUseCase,
                moderationHistoryQueryPort,
                detectionSettingsUseCase,
                groupAccessPort,
                callbackTokens,
                auditUseCase,
                properties,
                clock,
                antiScraperService,
                null);
    }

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
            Clock clock,
            AntiScraperService antiScraperService,
            UserPreferenceRepository userPreferenceRepository) {
        this(
                notificationPort,
                externalSourcesUseCase,
                workerHeartbeatUseCase,
                detectionQueryPort,
                whitelistUseCase,
                memberQueryPort,
                groupControl,
                monitoredGroupProvider,
                monitoredChatPort,
                clientRolesService,
                settingsProvider,
                publicChatLookupPort,
                workerControlPort,
                authService,
                moderationUseCase,
                moderationHistoryQueryPort,
                detectionSettingsUseCase,
                groupAccessPort,
                callbackTokens,
                auditUseCase,
                properties,
                clock,
                antiScraperService,
                userPreferenceRepository,
                null);
    }

    @org.springframework.beans.factory.annotation.Autowired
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
            Clock clock,
            AntiScraperService antiScraperService,
            UserPreferenceRepository userPreferenceRepository,
            PremiumSubscriptionService premiumSubscriptionService) {
        this.antiScraperService = antiScraperService;
        this.userPreferenceRepository = userPreferenceRepository;
        this.premiumSubscriptionService = premiumSubscriptionService;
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
        this.leadLimiter =
                new uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter(
                        2, Duration.ofHours(1), clock);
    }

    /** Sends the main Admin Hub card with inline navigation buttons. */
    public void sendAdminHub(long actorId) {
        View view = localizeView(actorId, buildAdminHubView(actorId));
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Returns the user's persisted interface language (defaults to Uzbek Latin). */
    public BotLanguage languageOf(long telegramUserId) {
        if (userPreferenceRepository == null) {
            return BotLanguage.UZL;
        }
        return userPreferenceRepository.findLanguage(telegramUserId).orElse(BotLanguage.UZL);
    }

    /** Saves the user's preferred language in PostgreSQL (shared with Web Panel). */
    public BotLanguage saveLanguage(long telegramUserId, BotLanguage language) {
        BotLanguage resolved = language != null ? language : BotLanguage.UZL;
        if (userPreferenceRepository != null) {
            userPreferenceRepository.saveLanguage(telegramUserId, resolved, clock.instant());
        }
        return resolved;
    }

    /** Builds the inline language switcher button for any role. */
    public NoticeButton languageSwitchButton(long telegramUserId) {
        BotLanguage lang = languageOf(telegramUserId);
        return cb(BotTextCatalog.t("lang.button", lang), LANG_SWITCH, "menu");
    }

    /** Renders the 3-language selector screen into the current message. */
    public void renderLanguageMenuIntoMessage(TelegramCallbackReceivedEvent event) {
        long userId = event.fromTelegramUserId();
        clearPrompt(event.chatId(), userId);
        BotLanguage current = languageOf(userId);
        String title = BotTextCatalog.t("lang.menu.title", current);
        List<List<NoticeButton>> rows =
                List.of(
                        List.of(
                                cb(
                                        markActive(
                                                BotTextCatalog.t("lang.btn.uzl", current),
                                                current == BotLanguage.UZL),
                                        LANG_SWITCH,
                                        "set:uzl")),
                        List.of(
                                cb(
                                        markActive(
                                                BotTextCatalog.t("lang.btn.uzc", current),
                                                current == BotLanguage.UZC),
                                        LANG_SWITCH,
                                        "set:uzc")),
                        List.of(
                                cb(
                                        markActive(
                                                BotTextCatalog.t("lang.btn.ru", current),
                                                current == BotLanguage.RU),
                                        LANG_SWITCH,
                                        "set:ru")),
                        List.of(cb(BotTextCatalog.t("lang.back", current), LANG_SWITCH, "back")));
        notificationPort.editChatMessage(event.chatId(), event.messageId(), title, rows);
    }

    /**
     * Sends the monitored group status card with inline action buttons (used by {@code /group}).
     */
    public void sendGroupCard() {
        View view = buildGroupView();
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the system status hub card with inline buttons (used by {@code /status}). */
    public void sendStatusCard(long actorId) {
        View view = buildAdminHubView(actorId);
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Renders the admin hub card inside an existing callback message. */
    public void renderHomeIntoMessage(TelegramCallbackReceivedEvent event) {
        clearPrompt(event.chatId(), event.fromTelegramUserId());
        renderEdited(event, buildAdminHubView(event.fromTelegramUserId()));
    }

    /** Sends the whitelist card with count and inline actions (used by {@code /whitelist}). */
    public void sendWhitelistCard() {
        View view = buildWhitelistView(0);
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the TDLib status card with inline actions (used by {@code /tdlib}). */
    public void sendTdlibCard() {
        View view = buildTdlibView();
        notificationPort.sendToAdminChat(view.text(), view.buttons());
    }

    /** Sends the help card with a Back-to-Menu button (used by {@code /help}). */
    public void sendHelpCard() {
        View view = buildHelpView();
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

    /** True only for real configured OWNER IDs (never affected by preview role). */
    boolean isRealOwner(long actorId) {
        return settingsProvider.configuredOwnerTelegramIds().contains(actorId);
    }

    /** Returns the active preview role for a real OWNER, always {@code OWNER} for others. */
    PreviewRole previewRole(long actorId) {
        if (!isRealOwner(actorId)) {
            return PreviewRole.OWNER;
        }
        return previewRoles.getOrDefault(actorId, PreviewRole.OWNER);
    }

    /** True when the actor is a real OWNER currently viewing the full OWNER role. */
    boolean isEffectiveOwner(long actorId) {
        return isRealOwner(actorId) && previewRole(actorId) == PreviewRole.OWNER;
    }

    /** Updates the preview role exclusively for a real OWNER. */
    void setPreviewRole(long actorId, PreviewRole role) {
        if (!isRealOwner(actorId) || role == null) {
            return;
        }
        if (role == PreviewRole.OWNER) {
            previewRoles.remove(actorId);
        } else {
            previewRoles.put(actorId, role);
        }
    }

    /** Parses a role name safely for {@link #ROLE_SWITCH} callbacks. */
    static Optional<PreviewRole> parsePreviewRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(PreviewRole.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /** Builds the bottom role-switch button (only meaningful for a real OWNER). */
    NoticeButton roleSwitchButton(long actorId) {
        PreviewRole current = previewRole(actorId);
        return cb("🎭 Rol: " + current.shortLabel + " ▾", ROLE_SWITCH, "menu");
    }

    /** Renders the OWNER-only role switcher screen into the current message. */
    void renderRoleSwitcherIntoMessage(TelegramCallbackReceivedEvent event) {
        long actorId = event.fromTelegramUserId();
        clearPrompt(event.chatId(), actorId);
        renderEdited(event, buildRoleSwitcherView(actorId));
    }

    private View buildRoleSwitcherView(long actorId) {
        PreviewRole current = previewRole(actorId);
        String text =
                "🎭 Rolni almashtirish (Faqat OWNER)\n\n"
                        + "Joriy ko'rinish: "
                        + current.fullLabel
                        + "\n\n"
                        + "Botni qaysi rol sifatida tekshirmoqchisiz?\n"
                        + "(Haqiqiy OWNER ruxsatingiz saqlanadi — istalgan payt qaytishingiz"
                        + " mumkin.)";
        List<List<NoticeButton>> rows =
                List.of(
                        List.of(
                                cb(
                                        markActive("👑 OWNER", current == PreviewRole.OWNER),
                                        ROLE_SWITCH,
                                        "set:OWNER"),
                                cb(
                                        markActive("🛡 ADMIN", current == PreviewRole.ADMIN),
                                        ROLE_SWITCH,
                                        "set:ADMIN")),
                        List.of(
                                cb(
                                        markActive(
                                                "💼 Boshqaruvchi (CLIENT_ADMIN)",
                                                current == PreviewRole.CLIENT_ADMIN),
                                        ROLE_SWITCH,
                                        "set:CLIENT_ADMIN")),
                        List.of(
                                cb(
                                        markActive(
                                                "👁 Kuzatuvchi (CLIENT_VIEWER)",
                                                current == PreviewRole.CLIENT_VIEWER),
                                        ROLE_SWITCH,
                                        "set:CLIENT_VIEWER")),
                        List.of(
                                cb(
                                        markActive(
                                                "👤 Oddiy foydalanuvchi (PUBLIC)",
                                                current == PreviewRole.PUBLIC),
                                        ROLE_SWITCH,
                                        "set:PUBLIC")),
                        List.of(cb("⬅️ Hozirgi menyuga qaytish", ROLE_SWITCH, "back")));
        return new View(text, rows);
    }

    /** Sends the public welcome & onboarding card for non-admin users in private chat. */
    public void sendPublicWelcome(long chatId) {
        View view = localizeView(chatId, buildPublicWelcomeView(chatId));
        notificationPort.sendToChat(chatId, view.text(), view.buttons());
    }

    /** Renders the public welcome view into the current message (for OWNER role preview). */
    void renderPublicWelcomeIntoMessage(TelegramCallbackReceivedEvent event) {
        clearPrompt(event.chatId(), event.fromTelegramUserId());
        View view = buildPublicWelcomeView(event.fromTelegramUserId());
        renderEdited(event, view);
    }

    /** Handles public onboarding info callbacks ({@code I}) in private chats without admin data. */
    public boolean handlePublicCallback(TelegramCallbackReceivedEvent event, AdminCallback cb) {
        if (cb.action() != PUBLIC_INFO) {
            return false;
        }
        String payload = cb.payload() != null ? cb.payload() : "back";
        long userId = event.fromTelegramUserId();
        boolean ownerPreview = isRealOwner(userId) && previewRole(userId) == PreviewRole.PUBLIC;
        if ("lead:prem".equals(payload) || "lead:aud".equals(payload)) {
            boolean isAudit = "lead:aud".equals(payload);
            String kind = isAudit ? "Guruh auditi" : "Premium ulash";
            String who =
                    event.fromUsername() != null && !event.fromUsername().isBlank()
                            ? "@" + event.fromUsername()
                            : "ID " + userId;
            boolean alreadyOpen = false;
            if (!ownerPreview && premiumSubscriptionService != null) {
                var outcome =
                        premiumSubscriptionService.submitRequest(
                                userId,
                                event.fromUsername(),
                                who,
                                null,
                                isAudit ? "AUDIT" : "PREMIUM",
                                null,
                                "Telegram Bot (ommaviy menyu)");
                if (outcome.rateLimited()) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(),
                            "Soatiga maksimal 3 ta so'rov yuborish mumkin",
                            true);
                    return true;
                }
                alreadyOpen = outcome.alreadyOpen();
            } else if (!ownerPreview && !leadLimiter.tryAcquire(String.valueOf(userId))) {
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        "Soatiga maksimal 2 ta so'rov yuborish mumkin",
                        true);
                return true;
            }
            if (!alreadyOpen) {
                String adminNotice =
                        "📩 Yangi mijoz so'rovi ("
                                + kind
                                + (ownerPreview ? " — sinov" : "")
                                + ")\n\n"
                                + "Foydalanuvchi: "
                                + who
                                + "\nTelegram ID: "
                                + userId;
                if (premiumSubscriptionService != null) {
                    notificationPort.sendToAdminChat(
                            adminNotice,
                            List.of(List.of(cb("💎 Premium so'rovlar", MENU_PREMIUM, "list"))));
                } else {
                    notificationPort.sendToAdminChat(adminNotice);
                }
            }
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    alreadyOpen
                            ? "Avvalgi so'rovingiz ko'rib chiqilmoqda"
                            : "So'rovingiz qabul qilindi!",
                    false);
            List<List<NoticeButton>> rows = new ArrayList<>();
            rows.add(List.of(cb("⬅️ Bosh sahifa", PUBLIC_INFO, "back")));
            if (ownerPreview) {
                rows.add(List.of(roleSwitchButton(userId)));
            }
            String replyText =
                    alreadyOpen
                            ? "⏳ Sizning avvalgi \""
                                    + kind
                                    + "\" so'rovingiz allaqachon ro'yxatga olingan va ko'rib"
                                    + " chiqilmoqda."
                            : "✅ So'rovingiz qabul qilindi va ro'yxatga saqlandi!\n\nXizmat turi: "
                                    + kind
                                    + "\nTez orada siz bilan bog'lanamiz.";
            notificationPort.editChatMessage(event.chatId(), event.messageId(), replyText, rows);
            return true;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        View view =
                switch (payload) {
                    case "how" -> buildPublicHowItWorksView(userId);
                    case "faq" -> buildPublicFaqView(userId);
                    case "demo" -> buildPublicDemoView(userId);
                    case "plans" -> buildPublicPricingView(userId);
                    default -> buildPublicWelcomeView(userId);
                };
        renderEdited(event, view);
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
            case MENU_ANTISCRAPER -> {
                handleAntiScraperMenu(event, cb.payload());
                yield true;
            }
            case MENU_PREMIUM -> {
                handlePremiumMenu(event, cb.payload());
                yield true;
            }
            case PROMPT_CANCEL -> {
                clearPrompt(event.chatId(), event.fromTelegramUserId());
                notificationPort.answerCallback(event.callbackQueryId(), "Bekor qilindi", false);
                View parent =
                        switch (cb.payload() != null ? cb.payload() : "") {
                            case "group" -> buildGroupView();
                            case "sources" -> buildSourcesListView(0);
                            case "whitelist" -> buildWhitelistView(0);
                            case "tdlib" -> buildTdlibView();
                            case "tenants" -> buildTenantsListView(0);
                            case "antiscraper" ->
                                    buildAntiScraperHubView(event.fromTelegramUserId());
                            default -> buildAdminHubView(event.fromTelegramUserId());
                        };
                renderEdited(event, parent);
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
     * prompt. Keeps the prompt open when validation fails so the admin can immediately retry.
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
        String text = event.text() != null ? event.text().trim() : "";

        boolean completed =
                switch (prompt.kind()) {
                    case SET_GROUP -> handleSetGroupInput(event, text);
                    case ADD_SOURCE -> handleAddSourceInput(event, text);
                    case WHITELIST_ADD -> handleWhitelistAddInput(event, text);
                    case WHITELIST_REMOVE -> handleWhitelistRemoveInput(event, text);
                    case TDLIB_CODE -> handleTdlibSecretInput(event, text, true);
                    case TDLIB_PASSWORD -> handleTdlibSecretInput(event, text, false);
                    case TENANT_ADD_CLIENT ->
                            handleTenantAddClientInput(event, prompt.context(), text);
                    case INSPECT_AD -> handleInspectAdInput(event, text);
                    case CANARY_CREATE -> handleCanaryCreateInput(event, text);
                    case WATCHLIST_ADD -> handleWatchlistAddInput(event, text);
                };
        if (completed) {
            pendingPrompts.remove(key);
        }
        return true;
    }

    // =========================================================================
    // View Builders
    // =========================================================================

    private View buildAdminHubView(long actorId) {
        String groupLine;
        if (monitoredChatPort != null) {
            int activeCount = monitoredChatPort.listByStatus(MonitoredChatStatus.ACTIVE).size();
            int waitingCount =
                    monitoredChatPort.listByStatus(MonitoredChatStatus.WAITING_ADMIN).size();
            if (activeCount > 0 || waitingCount > 0) {
                groupLine =
                        "🛡 Guruh/kanallar: "
                                + activeCount
                                + " ta faol"
                                + (waitingCount > 0
                                        ? " · " + waitingCount + " ta (admin kutilmoqda)"
                                        : "");
            } else {
                groupLine = "🛡 Kuzatilayotgan guruh: ULANMAGAN";
            }
        } else {
            Optional<LinkedGroup> groupOpt = monitoredGroupProvider.linkedGroup();
            groupLine =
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
        }

        String workerLine = formatWorkerLine();
        int activeSources = externalSourcesUseCase.listActive().size();
        int totalSources = externalSourcesUseCase.listAll().size();
        int pausedSources = Math.max(0, totalSources - activeSources);
        OutboxSnapshot outbox = notificationPort.outboxSnapshot();
        Instant now = clock.instant();
        DetectionStats stats24h = detectionQueryPort.getStats(now.minus(Duration.ofHours(24)), now);
        DetectionStats stats7d = detectionQueryPort.getStats(now.minus(Duration.ofDays(7)), now);

        boolean realOwner = isRealOwner(actorId);
        PreviewRole activePreview = previewRole(actorId);
        boolean isOwner = realOwner && activePreview == PreviewRole.OWNER;
        String previewBanner =
                realOwner && activePreview != PreviewRole.OWNER
                        ? "🧪 Ko'rish rejimi: " + activePreview.fullLabel + "\n"
                        : "";
        int pendingCount =
                (isOwner && monitoredChatPort != null)
                        ? monitoredChatPort
                                .listByStatus(MonitoredChatStatus.PENDING_APPROVAL)
                                .size()
                        : 0;
        String text =
                previewBanner
                        + hubTextBody(
                                actorId,
                                groupLine,
                                workerLine,
                                activeSources,
                                pausedSources,
                                outbox,
                                stats24h,
                                stats7d);
        List<List<NoticeButton>> buttons = new ArrayList<>();
        if (isOwner && monitoredChatPort != null) {
            buttons.add(
                    List.of(
                            cb("📥 So'rovlar (" + pendingCount + ")", MENU_TENANTS, "pend"),
                            cb("👥 Guruhlar va Mijozlar", MENU_TENANTS, "chats")));
            if (premiumSubscriptionService != null) {
                int premPending =
                        premiumSubscriptionService
                                .listAllRequests(PremiumRequestStatus.PENDING, 50)
                                .size();
                String premLabel =
                        premPending > 0
                                ? "💎 Premium va Obunalar (" + premPending + ")"
                                : "💎 Premium va Obunalar";
                buttons.add(List.of(cb(premLabel, MENU_PREMIUM, "list")));
            }
        }
        buttons.add(
                List.of(
                        cb("🛡 Kuzatilayotgan guruh", MENU_GROUP, "view"),
                        cb("📡 Tashqi manbalar", MENU_SOURCES, "list:0")));
        buttons.add(
                List.of(
                        cb("🚨 Shubhali a'zolar", MENU_SUSPECTS, "list:ALL:0"),
                        cb("📊 Statistika", MENU_STATS, "stats:7")));
        if (antiScraperService != null) {
            buttons.add(
                    List.of(
                            cb("🔍 E’lonni tekshirish", MENU_ANTISCRAPER, "insp"),
                            cb("🪤 O‘g‘irlanishga qarshi", MENU_ANTISCRAPER, "menu")));
        }
        buttons.add(
                List.of(
                        cb("📋 Kunlik hisobot", MENU_STATS, "digest"),
                        cb("✅ Oq ro‘yxat", MENU_WHITELIST, "view:0")));
        buttons.add(
                List.of(
                        cb("🔌 Kuzatuv xizmati", MENU_TDLIB, "status"),
                        cb("🌐 Web boshqaruv paneli", MENU_PANEL, "menu")));
        buttons.add(
                List.of(
                        cb("⚙️ Sozlamalar", MENU_SETTINGS, "view"),
                        cb("❓ Yo'riqnoma", MENU_HELP, "admin"),
                        cb("🔄 Yangilash", MENU_HOME, "home")));
        if (realOwner) {
            buttons.add(List.of(languageSwitchButton(actorId), roleSwitchButton(actorId)));
        } else {
            buttons.add(List.of(languageSwitchButton(actorId)));
        }
        return new View(text, buttons);
    }

    private String hubTextBody(
            long actorId,
            String groupLine,
            String workerLine,
            int activeSources,
            int pausedSources,
            OutboxSnapshot outbox,
            DetectionStats stats24h,
            DetectionStats stats7d) {
        String sourceSummary =
                activeSources
                        + " faol"
                        + (pausedSources > 0 ? " (" + pausedSources + " to'xtatilgan)" : "");
        return "🛡 PosbonOnlineBot — Boshqaruv Markazi\n"
                + "Boshqaruvchi ID: "
                + actorId
                + " | Ulanish: "
                + (properties.telegram().pollingEnabled() ? "Doimiy tekshiruv" : "Tezkor ulanish")
                + "\n\n"
                + groupLine
                + "\n📡 Tashqi manbalar: "
                + sourceSummary
                + "\n🔌 "
                + workerLine
                + "\n📬 Yuborilishi kutilayotgan xabarlar: "
                + outbox.pending()
                + " kutilmoqda · "
                + outbox.failedLast24h()
                + " xato (24 soat)\n\n"
                + "📊 24 soat: "
                + stats24h.alertsTotal()
                + " ogohlantirish ("
                + stats24h.criticalAlerts()
                + " juda yuqori, "
                + stats24h.highAlerts()
                + " yuqori) · "
                + stats24h.bansCount()
                + " bloklash\n"
                + "📈 7 kun: "
                + stats7d.alertsTotal()
                + " ogohlantirish · "
                + stats7d.bansCount()
                + " bloklash · "
                + stats7d.falsePositivesCount()
                + " noto‘g‘ri\n\n"
                + "Bo‘limni tanlang:";
    }

    private View buildPublicWelcomeView(long actorId) {
        boolean ownerPreview = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.PUBLIC;
        String botUsername = groupAccessPort.botUsername().orElse(DEFAULT_BOT_USERNAME);
        String text =
                (ownerPreview ? "🧪 Ko‘rish rejimi: Oddiy foydalanuvchi\n\n" : "")
                        + "🛡 PosbonOnlineBot — Guruh va Kanallar Himoyachisi\n\n"
                        + "Guruh va kanalingizni e'lon o'g'rilari va yashirin akkauntlardan"
                        + " 24/7 himoya qilamiz.\n\n"
                        + "• Guruhga yozmaydi va xabar o'chirmaydi\n"
                        + "• Hech qachon avtomatik bloklamaydi — qarorni doim siz qabul qilasiz\n"
                        + "• Har bir shubhali holatda aniq dalil ko'rsatadi\n\n"
                        + "3 oddiy qadam:\n"
                        + "1) Botni guruhingizga Bloklash huquqi bilan admin qiling\n"
                        + "2) Biz kuzatuvni yoqamiz\n"
                        + "3) Aniq dalilli ogohlantirish olasiz";

        List<List<NoticeButton>> buttons = new ArrayList<>();
        buttons.add(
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
                                        + "?startchannel=true&admin=post_messages+delete_messages+invite_users+manage_chat")));
        buttons.add(
                List.of(
                        cb("ℹ️ Qanday ishlaydi?", PUBLIC_INFO, "how"),
                        cb("❓ Savol-javob (FAQ)", PUBLIC_INFO, "faq")));
        buttons.add(
                List.of(
                        cb("👁 Namuna ogohlantirish", PUBLIC_INFO, "demo"),
                        cb("💎 Bepul va Premium", PUBLIC_INFO, "plans")));
        buttons.add(
                List.of(
                        cb("📩 Buyurtma / Audit", PUBLIC_INFO, "lead:aud"),
                        languageSwitchButton(actorId)));
        if (ownerPreview) {
            buttons.add(List.of(roleSwitchButton(actorId)));
        }
        return new View(text, buttons);
    }

    private View buildPublicHowItWorksView(long actorId) {
        boolean ownerPreview = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.PUBLIC;
        String botUsername = groupAccessPort.botUsername().orElse(DEFAULT_BOT_USERNAME);
        String text =
                "ℹ️ PosbonOnlineBot qanday ishlaydi?\n\n"
                        + "1️⃣ Jim kuzatuv: bot guruhdagi yangi e'lonlar va kirishlarni kuzatadi,"
                        + " lekin guruhga yozmaydi va oddiy a'zolarga xalaqit bermaydi.\n"
                        + "2️⃣ Dalil yig'ish: e'lon boshqa guruhga soniyalar ichida ko'chirilsa,"
                        + " ommaviy kirish to'lqini bo'lsa yoki profilda tashqi guruh havolasi"
                        + " chiqsa, xavf baholanadi.\n"
                        + "3️⃣ Sizning qaroringiz: shubhali akkaunt bo'yicha sizga aniq dalil bilan"
                        + " xabar keladi — bloklash, kuzatish yoki oq ro'yxatga qo'shishni o'zingiz"
                        + " tanlaysiz.\n"
                        + "4️⃣ Maxfiylik: har bir guruh ma'lumoti alohida saqlanadi, telefon"
                        + " raqamlari shifrlanadi.";

        List<List<NoticeButton>> buttons = new ArrayList<>();
        buttons.add(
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
                                        + "?startchannel=true&admin=post_messages+delete_messages+invite_users+manage_chat")));
        buttons.add(
                List.of(
                        cb("❓ Savol-javob", PUBLIC_INFO, "faq"),
                        cb("👁 Namuna ogohlantirish", PUBLIC_INFO, "demo")));
        buttons.add(
                List.of(
                        cb("💎 Bepul va Premium", PUBLIC_INFO, "plans"),
                        cb("⬅️ Orqaga", PUBLIC_INFO, "back")));
        if (ownerPreview) {
            buttons.add(List.of(roleSwitchButton(actorId)));
        }
        return new View(text, buttons);
    }

    private View buildPublicDemoView(long actorId) {
        boolean ownerPreview = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.PUBLIC;
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb("💎 Bepul va Premium", PUBLIC_INFO, "plans"),
                        cb("📩 Buyurtma / Audit", PUBLIC_INFO, "lead:aud")));
        rows.add(
                List.of(
                        cb("❓ Savol-javob", PUBLIC_INFO, "faq"),
                        cb("⬅️ Orqaga", PUBLIC_INFO, "back")));
        if (ownerPreview) {
            rows.add(List.of(roleSwitchButton(actorId)));
        }
        return new View(DEMO_ALERT_TEXT, rows);
    }

    private View buildPublicFaqView(long actorId) {
        boolean ownerPreview = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.PUBLIC;
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb("💎 Bepul va Premium", PUBLIC_INFO, "plans"),
                        cb("📩 Buyurtma / Audit", PUBLIC_INFO, "lead:aud")));
        rows.add(List.of(cb("⬅️ Orqaga", PUBLIC_INFO, "back")));
        if (ownerPreview) {
            rows.add(List.of(roleSwitchButton(actorId)));
        }
        return new View(FAQ_TEXT, rows);
    }

    private View buildPublicPricingView(long actorId) {
        boolean ownerPreview = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.PUBLIC;
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb("📩 Premium so'rash", PUBLIC_INFO, "lead:prem"),
                        cb("🔎 Guruh auditi", PUBLIC_INFO, "lead:aud")));
        if (!properties.telegram().premiumContactUsername().isBlank()) {
            rows.add(
                    List.of(
                            NoticeButton.link(
                                    "💬 Bog'lanish",
                                    "https://t.me/"
                                            + properties.telegram().premiumContactUsername())));
        }
        rows.add(
                List.of(
                        cb("❓ Savol-javob", PUBLIC_INFO, "faq"),
                        cb("⬅️ Orqaga", PUBLIC_INFO, "back")));
        if (ownerPreview) {
            rows.add(List.of(roleSwitchButton(actorId)));
        }
        return new View(PRICING_TEXT, rows);
    }

    // =========================================================================
    // Submenu Handlers
    // =========================================================================

    private void handleGroupMenu(TelegramCallbackReceivedEvent event, String payload) {
        if ("add".equals(payload)) {
            setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.SET_GROUP);
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Guruh yoki kanalni yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "🛡 Guruh yoki kanal qo'shish\n\n"
                                    + "Quyidagilardan birini shu chatga yuboring:\n"
                                    + "• @username manzili (masalan: @chust_toshkent_pop)\n"
                                    + "• Raqamli Chat ID (masalan: -1001234567890)\n"
                                    + "• Yoki o'sha guruh/kanaldan xabar forward qiling\n\n"
                                    + "ℹ️ Bot hali admin bo'lmasa ham bemalol qo'shishingiz"
                                    + " mumkin — egasi botni \"Ban users\" huquqi bilan Admin"
                                    + " qilishi bilanoq kuzatuv AVTOMATIK boshlanadi.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "group")))));
            return;
        }
        if (payload != null && payload.startsWith("chk:")) {
            String sid = payload.substring(4);
            Optional<MonitoredChat> found = findChatByPrefix(sid);
            if (found.isEmpty()) {
                notificationPort.answerCallback(event.callbackQueryId(), "Chat topilmadi", true);
                return;
            }
            groupControl.recheckChat(event, found.get().id());
            return;
        }
        if (payload != null && payload.startsWith("del:")) {
            String sid = payload.substring(4);
            Optional<MonitoredChat> found = findChatByPrefix(sid);
            if (found.isEmpty() || monitoredChatPort == null) {
                notificationPort.answerCallback(event.callbackQueryId(), "Chat topilmadi", true);
                return;
            }
            monitoredChatPort.changeStatus(
                    found.get().id(), MonitoredChatStatus.UNLINKED, Optional.empty());
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Ro'yxatdan olib tashlandi", false);
            renderEdited(event, buildGroupView());
            return;
        }
        if ("unlink".equals(payload)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            groupControl.requestUnlink();
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildGroupView());
    }

    private View buildGroupView() {
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("➕ Guruh / Kanal qo'shish", MENU_GROUP, "add")));
        if (monitoredChatPort != null) {
            List<MonitoredChat> waiting =
                    monitoredChatPort.listByStatus(MonitoredChatStatus.WAITING_ADMIN);
            for (MonitoredChat c : waiting.stream().limit(4).toList()) {
                String sid = c.id().toString().substring(0, 8);
                rows.add(
                        List.of(
                                cb("🔄 " + truncateLabel(c.title(), 16), MENU_GROUP, "chk:" + sid),
                                cb("🗑 O'chirish", MENU_GROUP, "del:" + sid)));
            }
        }
        if (monitoredGroupProvider.linkedGroup().isPresent()) {
            rows.add(List.of(cb("⏸ Kuzatuvni to'xtatish", MENU_GROUP, "unlink")));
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
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "sources")))));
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
                        .append(chatTypeUz(src.sourceType()))
                        .append('\n');

                String label = truncateLabel(src.title(), 24);
                rows.add(
                        List.of(
                                cb(
                                        (active ? "⏸ To‘xtatish: " : "▶️ Yoqish: ") + label,
                                        MENU_SOURCES,
                                        "tog:" + shortId)));
                rows.add(
                        List.of(
                                cb(
                                        "🗑 O‘chirish (#" + (i + 1) + ")",
                                        MENU_SOURCES,
                                        "del:" + shortId)));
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
                                markActive("🔴 Juda", "CRITICAL".equalsIgnoreCase(levelKey)),
                                MENU_SUSPECTS,
                                "list:CRITICAL:0"),
                        cb(
                                markActive("🟠 Yuqori", "HIGH".equalsIgnoreCase(levelKey)),
                                MENU_SUSPECTS,
                                "list:HIGH:0"),
                        cb(
                                markActive("🔵 O‘rtacha", "MEDIUM".equalsIgnoreCase(levelKey)),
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
                        .append(riskShortLabelUz(m.riskLevel()))
                        .append(" (")
                        .append(m.riskScore())
                        .append(") · ")
                        .append(who)
                        .append(" [")
                        .append(memberStatusUz(m.membershipStatus()))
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
                    .append(" ")
                    .append(riskLabelUz(m.currentRisk().riskLevel()))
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
                .append(memberStatusUz(m.membershipStatus()))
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
                    List.of(cb("🔓 Blokdan ochish", MENU_SUSPECTS, "act:U:" + m.telegramUserId())));
        } else {
            rows.add(
                    List.of(
                            cb("🚫 Bloklash", MENU_SUSPECTS, "act:B:" + m.telegramUserId()),
                            cb("👁 Kuzatish 7 kun", MENU_SUSPECTS, "act:W:" + m.telegramUserId()),
                            cb("✅ Noto‘g‘ri", MENU_SUSPECTS, "act:F:" + m.telegramUserId())));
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
                        .orElse("📋 Oxirgi 24 soatda o‘rtacha xavfli yangi holatlar yo‘q.");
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
                                + "• Jami ogohlantirishlar: %d\n"
                                + "• 🔴 Juda yuqori xavf: %d | 🟠 Yuqori xavf: %d\n"
                                + "• 🚫 Bloklash: %d | ✅ Noto‘g‘ri ogohlantirish: %d (%.1f%%)\n"
                                + "• 📡 Faol tashqi manbalar: %d ta\n"
                                + "• 📬 Yuborilishi kutilayotgan: %d kutilmoqda · %d jarayonda · %d"
                                + " xato (24 soat)",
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
                        List.of(cb("📋 Kunlik hisobot", MENU_STATS, "digest")),
                        navFooter(MENU_STATS, "stats:" + days)));
    }

    private void handleWhitelistMenu(TelegramCallbackReceivedEvent event, String payload) {
        if ("add".equals(payload)) {
            setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.WHITELIST_ADD);
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Foydalanuvchini yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "✅ Oq ro'yxatga qo'shish\n\n"
                                    + "Foydalanuvchining Telegram ID raqami yoki @username'ini (va"
                                    + " ixtiyoriy sababini) yuboring.\n"
                                    + "Masalan: 123456789 Doimiy haydovchi\n"
                                    + "Yoki: @ali_driver",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "whitelist")))));
            return;
        }
        if ("rem".equals(payload)) {
            setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.WHITELIST_REMOVE);
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Foydalanuvchini yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "➖ Oq ro'yxatdan chiqarish\n\n"
                                    + "Foydalanuvchining Telegram ID raqami yoki @username'ini"
                                    + " yuboring.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "whitelist")))));
            return;
        }
        if (payload != null && payload.startsWith("rm:")) {
            Long uid = tryParseLong(payload.substring(3));
            if (uid != null) {
                String actor =
                        event.fromUsername() != null
                                ? "@" + event.fromUsername()
                                : String.valueOf(event.fromTelegramUserId());
                whitelistUseCase.removeFromWhitelist(uid, event.fromTelegramUserId(), actor);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Oq ro'yxatdan chiqarildi", false);
            } else {
                notificationPort.answerCallback(event.callbackQueryId(), "Topilmadi", true);
            }
            renderEdited(event, buildWhitelistView(0));
            return;
        }
        int page =
                payload != null && payload.startsWith("view:")
                        ? parseIntOrDefault(payload.substring(5), 0)
                        : 0;
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildWhitelistView(page));
    }

    private View buildWhitelistView(int requestedPage) {
        long total = whitelistUseCase.countWhitelisted();
        int totalPages = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
        List<ManageWhitelistUseCase.WhitelistEntryView> entries =
                whitelistUseCase.listWhitelisted(PAGE_SIZE, page * PAGE_SIZE);

        StringBuilder sb = new StringBuilder("✅ Oq ro'yxat (" + total + " ta)\n\n");
        sb.append(
                "Ishonchli deb belgilangan a'zolar uchun kuchsiz shubha signallari"
                        + " bostiriladi — faqat aniq nusxa ko'chirish dalili chiqsa xabar"
                        + " beriladi.\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (entries.isEmpty()) {
            sb.append("Hozircha oq ro'yxat bo'sh.");
        } else {
            for (ManageWhitelistUseCase.WhitelistEntryView e : entries) {
                String who =
                        e.username() != null
                                ? "@" + e.username()
                                : (e.displayName() != null
                                        ? e.displayName()
                                        : "ID " + e.telegramUserId());
                sb.append("• ").append(who).append(" (").append(e.telegramUserId()).append(")");
                if (e.reason() != null && !e.reason().isBlank()) {
                    sb.append(" — ").append(e.reason());
                }
                sb.append('\n');
                rows.add(
                        List.of(
                                cb(
                                        "➖ " + truncateLabel(who, 18),
                                        MENU_WHITELIST,
                                        "rm:" + e.telegramUserId())));
            }
        }
        rows.add(
                List.of(
                        cb("➕ Qo'shish", MENU_WHITELIST, "add"),
                        cb("➖ Chiqarish", MENU_WHITELIST, "rem")));
        if (totalPages > 1) {
            List<NoticeButton> pager = new ArrayList<>();
            if (page > 0) {
                pager.add(cb("⬅️ Oldingi", MENU_WHITELIST, "view:" + (page - 1)));
            }
            if (page + 1 < totalPages) {
                pager.add(cb("Keyingi ➡️", MENU_WHITELIST, "view:" + (page + 1)));
            }
            if (!pager.isEmpty()) {
                rows.add(pager);
            }
        }
        rows.add(navFooter(MENU_WHITELIST, "view:" + page));
        return new View(sb.toString().trim(), rows);
    }

    private void handleTdlibMenu(TelegramCallbackReceivedEvent event, String payload) {
        if ("code".equals(payload)) {
            if (!workerControlPort.isConfigured()) {
                notificationPort.answerCallback(
                        event.callbackQueryId(), "TDLib worker o'chirilgan", true);
                renderEdited(event, buildTdlibView());
                return;
            }
            setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.TDLIB_CODE);
            notificationPort.answerCallback(event.callbackQueryId(), "OTP kodni yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "🔑 TDLib Telegram OTP kodini yuboring (masalan: 12345).\n\n"
                                    + "Xavfsizlik: yuborgan xabaringiz darhol o'chiriladi va"
                                    + " audit/loglarga yozilmaydi.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tdlib")))));
            return;
        }
        if ("pass".equals(payload)) {
            if (!workerControlPort.isConfigured()) {
                notificationPort.answerCallback(
                        event.callbackQueryId(), "TDLib worker o'chirilgan", true);
                renderEdited(event, buildTdlibView());
                return;
            }
            setPrompt(event.chatId(), event.fromTelegramUserId(), PromptKind.TDLIB_PASSWORD);
            notificationPort.answerCallback(event.callbackQueryId(), "2FA parolni yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "🔐 TDLib 2FA parolini yuboring.\n\n"
                                    + "Xavfsizlik: yuborgan xabaringiz darhol o'chiriladi va"
                                    + " audit/loglarga yozilmaydi.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tdlib")))));
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildTdlibView());
    }

    private View buildTdlibView() {
        boolean configured = workerControlPort.isConfigured();
        Optional<WorkerControlStatus> liveOpt =
                configured ? workerControlPort.fetchStatus() : Optional.empty();
        Optional<WorkerStatusView> dbOpt = workerHeartbeatUseCase.latestStatus();
        boolean awaitingCode = liveOpt.map(WorkerControlStatus::awaitingCode).orElse(false);
        boolean awaitingPass = liveOpt.map(WorkerControlStatus::awaitingPassword).orElse(false);
        String authState =
                liveOpt.map(WorkerControlStatus::authState)
                        .or(() -> dbOpt.map(WorkerStatusView::authState))
                        .orElse("");
        boolean authRequired =
                awaitingCode || awaitingPass || "AUTH_REQUIRED".equalsIgnoreCase(authState);

        List<List<NoticeButton>> rows = new ArrayList<>();
        TdlibConnectionState canonicalState = resolveTdlibState(configured, liveOpt, dbOpt);
        String body;
        if (canonicalState == TdlibConnectionState.DISABLED) {
            body =
                    "🔌 Tashqi manbalarni kuzatish xizmati\n\n"
                            + "Holat: "
                            + BotTextCatalog.tdlibLabel(canonicalState, BotLanguage.UZL)
                            + " (DISABLED)\n"
                            + "Tashqi manbalarni kuzatish xizmati hozircha o‘chirilgan.\n"
                            + "Boshqa guruhlarga ko‘chirilgan e’lonlarni avtomatik ushlash uchun"
                            + " qo‘llanmaga muvofiq alohida kuzatuvchi akkaunt ulanadi.\n\n"
                            + "✅ Hozir ham to‘liq ishlayotgan vositalar:\n"
                            + "• 🔍 E’lonni tekshirish (forward qilingan kartochka)\n"
                            + "• 🪤 Tuzoq e’lonlar\n"
                            + "• 🚫 Bot qora ro‘yxati\n\n"
                            + "Faol manbalar: "
                            + externalSourcesUseCase.listActive().size()
                            + " ta";
        } else {
            body =
                    "🔌 Tashqi manbalarni kuzatish xizmati\n\n"
                            + formatWorkerLine()
                            + "\nFaol manbalar: "
                            + externalSourcesUseCase.listActive().size()
                            + " ta"
                            + (authRequired
                                    ? "\n\nKuzatish xizmati tasdiqlash kutyapti. Pastdagi tugmalar"
                                            + " orqali bir martalik kod yoki qo‘shimcha parolni"
                                            + " kiriting."
                                    : "");
            if (configured && authRequired) {
                List<NoticeButton> authRow = new ArrayList<>();
                if (awaitingCode || !awaitingPass) {
                    authRow.add(cb("🔑 OTP kod kiritish", MENU_TDLIB, "code"));
                }
                if (awaitingPass || !awaitingCode) {
                    authRow.add(cb("🔐 2FA parol kiritish", MENU_TDLIB, "pass"));
                }
                if (!authRow.isEmpty()) {
                    rows.add(authRow);
                }
            }
        }
        rows.add(navFooter(MENU_TDLIB, "status"));
        return new View(body, rows);
    }

    private void handlePanelMenu(TelegramCallbackReceivedEvent event, String payload) {
        boolean isOwner = isEffectiveOwner(event.fromTelegramUserId());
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
                                + "• A2 tezkor nusxa chegarasi: %d soniya (%d marta / 24 soat)\n"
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
                        + "/start · /status · /group · /set_group · /sources\n"
                        + "/suspects · /stats · /digest · /whitelist\n"
                        + "/tdlib_status · /web_login · /cancel\n\n"
                        + "Web Admin Panel orqali barcha sozlamalar va batafsil tahlilni"
                        + " boshqarishingiz mumkin.";
        return new View(text, List.of(List.of(cb("🏠 Bosh menyu", MENU_HOME, "home"))));
    }

    private void handleTenantsMenu(TelegramCallbackReceivedEvent event, String payload) {
        if (!isEffectiveOwner(event.fromTelegramUserId()) || monitoredChatPort == null) {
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
            renderEdited(event, buildTenantsListView(0));
            return;
        }
        if ("rev".equals(cmd) && seg.length >= 3 && clientRolesService != null) {
            Optional<MonitoredChat> chatOpt = findChatByPrefix(seg[1]);
            if (chatOpt.isPresent()) {
                MonitoredChat chat = chatOpt.get();
                Optional<ClientChatRole> roleOpt =
                        clientRolesService.listByChat(chat.id()).stream()
                                .filter(r -> r.id().toString().startsWith(seg[2]))
                                .findFirst();
                if (roleOpt.isPresent()) {
                    ClientChatRole r = roleOpt.get();
                    String who =
                            r.telegramUsername() != null
                                    ? "@" + r.telegramUsername()
                                    : "ID " + r.telegramUserId();
                    String cid = chat.id().toString().substring(0, 8);
                    String rid = r.id().toString().substring(0, 8);
                    notificationPort.answerCallback(event.callbackQueryId(), "", false);
                    renderEdited(
                            event,
                            new View(
                                    "⚠️ Ruxsatni bekor qilishni tasdiqlang\n\n"
                                            + "Mijoz: "
                                            + who
                                            + (r.telegramUserId() != null
                                                    ? " (ID: " + r.telegramUserId() + ")"
                                                    : "")
                                            + "\nGuruh: "
                                            + chat.title()
                                            + "\nRol: "
                                            + r.role()
                                            + "\n\nDarhol bot va Web Panel kirishi yopiladi.",
                                    List.of(
                                            List.of(
                                                    cb(
                                                            "✅ Ha, ruxsatni olish",
                                                            MENU_TENANTS,
                                                            "revok:" + cid + ":" + rid),
                                                    cb(
                                                            "❌ Bekor qilish",
                                                            MENU_TENANTS,
                                                            "cl:" + cid)))));
                    return;
                }
            }
        }
        if ("revok".equals(cmd) && seg.length >= 3 && clientRolesService != null) {
            Optional<MonitoredChat> chatOpt = findChatByPrefix(seg[1]);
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
                        event.callbackQueryId(), "Mijoz ruxsati bekor qilindi", false);
                renderEdited(event, buildChatClientsView(chat));
                return;
            }
        }
        if ("rtog".equals(cmd) && seg.length >= 3 && clientRolesService != null) {
            Optional<MonitoredChat> chatOpt = findChatByPrefix(seg[1]);
            if (chatOpt.isPresent()) {
                MonitoredChat chat = chatOpt.get();
                clientRolesService.listByChat(chat.id()).stream()
                        .filter(r -> r.id().toString().startsWith(seg[2]))
                        .findFirst()
                        .ifPresent(
                                r -> {
                                    uz.chustpop.antiuserbot.admin.domain.ClientRoleType nextRole =
                                            r.role()
                                                            == uz.chustpop.antiuserbot.admin.domain
                                                                    .ClientRoleType.CLIENT_ADMIN
                                                    ? uz.chustpop.antiuserbot.admin.domain
                                                            .ClientRoleType.CLIENT_VIEWER
                                                    : uz.chustpop.antiuserbot.admin.domain
                                                            .ClientRoleType.CLIENT_ADMIN;
                                    if (r.isPendingClaim() && r.telegramUsername() != null) {
                                        clientRolesService.assignRoleByUsername(
                                                chat.id(),
                                                r.telegramUsername(),
                                                r.displayName(),
                                                nextRole,
                                                event.fromTelegramUserId(),
                                                event.fromUsername(),
                                                "OWNER",
                                                r.expiresAt());
                                    } else if (r.telegramUserId() != null) {
                                        clientRolesService.assignRole(
                                                chat.id(),
                                                r.telegramUserId(),
                                                r.telegramUsername(),
                                                r.displayName(),
                                                nextRole,
                                                event.fromTelegramUserId(),
                                                event.fromUsername(),
                                                "OWNER",
                                                r.expiresAt());
                                    }
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(),
                                            "Rol: " + ClientBotMenuService.roleUz(nextRole),
                                            false);
                                });
                renderEdited(event, buildChatClientsView(chat));
                return;
            }
        }
        if ("exp".equals(cmd) && seg.length >= 4 && clientRolesService != null) {
            Optional<MonitoredChat> chatOpt = findChatByPrefix(seg[1]);
            int days = parseIntOrDefault(seg[3], 30);
            if (chatOpt.isPresent()) {
                MonitoredChat chat = chatOpt.get();
                clientRolesService.listByChat(chat.id()).stream()
                        .filter(r -> r.id().toString().startsWith(seg[2]))
                        .findFirst()
                        .ifPresent(
                                r -> {
                                    Instant base =
                                            r.expiresAt() != null
                                                            && r.expiresAt()
                                                                    .isAfter(clock.instant())
                                                    ? r.expiresAt()
                                                    : clock.instant();
                                    Instant nextExp =
                                            days > 0 ? base.plus(Duration.ofDays(days)) : null;
                                    if (r.isPendingClaim() && r.telegramUsername() != null) {
                                        clientRolesService.assignRoleByUsername(
                                                chat.id(),
                                                r.telegramUsername(),
                                                r.displayName(),
                                                r.role(),
                                                event.fromTelegramUserId(),
                                                event.fromUsername(),
                                                "OWNER",
                                                nextExp);
                                    } else if (r.telegramUserId() != null) {
                                        clientRolesService.assignRole(
                                                chat.id(),
                                                r.telegramUserId(),
                                                r.telegramUsername(),
                                                r.displayName(),
                                                r.role(),
                                                event.fromTelegramUserId(),
                                                event.fromUsername(),
                                                "OWNER",
                                                nextExp);
                                    }
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(),
                                            nextExp != null
                                                    ? "Muddat: +" + days + " kun"
                                                    : "Muddat: Cheksiz",
                                            false);
                                });
                renderEdited(event, buildChatClientsView(chat));
                return;
            }
        }
        if ("chats".equals(cmd) || payload.startsWith("chats:")) {
            int page =
                    payload.startsWith("chats:") ? parseIntOrDefault(payload.substring(6), 0) : 0;
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(event, buildTenantsListView(page));
            return;
        }
        if ("addc".equals(cmd) && seg.length >= 2) {
            setPrompt(
                    event.chatId(),
                    event.fromTelegramUserId(),
                    PromptKind.TENANT_ADD_CLIENT,
                    seg[1]);
            notificationPort.answerCallback(
                    event.callbackQueryId(), "@username yoki ID yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "➕ Mijoz biriktirish\n\n"
                                    + "Mijozning @username i yoki Telegram ID raqamini (va ixtiyoriy"
                                    + " rolini) yuboring:\n"
                                    + "• Masalan: @Shuhrat_373 (yoki @Shuhrat_373 VIEWER)\n"
                                    + "• Yoki: 123456789 ADMIN\n"
                                    + "• Rol yozilmasa CLIENT_ADMIN beriladi.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tenants")))));
            return;
        }
        if ("code".equals(cmd) && seg.length >= 3 && clientRolesService != null) {
            Optional<MonitoredChat> chatOpt = findChatByPrefix(seg[1]);
            if (chatOpt.isPresent()) {
                MonitoredChat chat = chatOpt.get();
                clientRolesService.listByChat(chat.id()).stream()
                        .filter(r -> r.id().toString().startsWith(seg[2]))
                        .findFirst()
                        .ifPresent(
                                r -> {
                                    if (r.isPendingClaim()) {
                                        notificationPort.answerCallback(
                                                event.callbackQueryId(),
                                                "Mijoz avval botga /start bosishi kerak",
                                                true);
                                        return;
                                    }
                                    IssuedCode issued =
                                            authService.issueOneTimeCode(
                                                    r.telegramUserId(), r.role().name());
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(),
                                            "Kirish kodi yaratildi",
                                            false);
                                    notificationPort.sendToAdminChat(
                                            "🔑 Mijoz Web Panel kirish kodi ("
                                                    + chat.title()
                                                    + ")\n"
                                                    + "Foydalanuvchi: "
                                                    + (r.telegramUsername() != null
                                                            ? "@" + r.telegramUsername()
                                                            : "ID " + r.telegramUserId())
                                                    + "\nRol: "
                                                    + issued.role()
                                                    + "\nKod: "
                                                    + issued.code()
                                                    + "\nMuddati: "
                                                    + properties.ops().loginCodeTtlMinutes()
                                                    + " daqiqa"
                                                    + formatPanelAddressBlock());
                                });
                return;
            }
        }
        if ("cl".equals(cmd) && seg.length >= 2) {
            Optional<MonitoredChat> chatOpt = findChatByPrefix(seg[1]);
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            if (chatOpt.isPresent()) {
                renderEdited(event, buildChatClientsView(chatOpt.get()));
                return;
            }
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildTenantsListView(0));
    }

    private View buildTenantsListView(int requestedPage) {
        List<MonitoredChat> chats = monitoredChatPort.listAll();
        int totalPages = Math.max(1, (chats.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
        List<MonitoredChat> slice =
                chats.stream().skip((long) page * PAGE_SIZE).limit(PAGE_SIZE).toList();
        StringBuilder sb = new StringBuilder("👥 Guruhlar va Mijozlar (" + chats.size() + ")\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("➕ Guruh / Kanal qo'shish", MENU_GROUP, "add")));
        if (slice.isEmpty()) {
            sb.append("Hozircha ro'yxatdan o'tgan guruh/kanallar yo'q.");
        } else {
            for (MonitoredChat c : slice) {
                String sid = c.id().toString().substring(0, 8);
                String badge =
                        switch (c.status()) {
                            case ACTIVE -> "✅ Faol";
                            case WAITING_ADMIN -> "⏳ Admin kutilmoqda";
                            case PENDING_APPROVAL -> "📥 Tasdiq kutilmoqda";
                            case PAUSED -> "⏸ To‘xtatilgan";
                            case REJECTED -> "❌ Rad etilgan";
                            case UNLINKED -> "🔌 Uzilgan";
                        };
                sb.append("• [")
                        .append(badge)
                        .append("] ")
                        .append(c.title())
                        .append(" (")
                        .append(c.telegramChatId())
                        .append(")\n");
                String label = truncateLabel(c.title(), 26);
                if (c.status() == MonitoredChatStatus.WAITING_ADMIN) {
                    rows.add(List.of(cb("🔄 Tekshirish: " + label, MENU_GROUP, "chk:" + sid)));
                } else {
                    rows.add(
                            List.of(
                                    cb(
                                            (c.isActive() ? "⏸ To‘xtatish: " : "▶️ Yoqish: ")
                                                    + label,
                                            MENU_TENANTS,
                                            "tog:" + sid)));
                }
                rows.add(List.of(cb("👤 Mijozlar: " + label, MENU_TENANTS, "cl:" + sid)));
            }
        }
        if (totalPages > 1) {
            List<NoticeButton> pager = new ArrayList<>();
            if (page > 0) {
                pager.add(cb("⬅️ Oldingi", MENU_TENANTS, "chats:" + (page - 1)));
            }
            if (page + 1 < totalPages) {
                pager.add(cb("Keyingi ➡️", MENU_TENANTS, "chats:" + (page + 1)));
            }
            if (!pager.isEmpty()) {
                rows.add(pager);
            }
        }
        rows.add(navFooter(MENU_TENANTS, "chats:" + page));
        return new View(sb.toString().trim(), rows);
    }

    private View buildChatClientsView(MonitoredChat chat) {
        List<ClientChatRole> roles =
                clientRolesService != null ? clientRolesService.listByChat(chat.id()) : List.of();
        String cid = chat.id().toString().substring(0, 8);
        StringBuilder sb =
                new StringBuilder("👤 Mijozlar — " + chat.title() + " (" + roles.size() + ")\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("➕ Mijoz biriktirish", MENU_TENANTS, "addc:" + cid)));
        if (roles.isEmpty()) {
            sb.append("Hozircha mijoz biriktirilmagan. Pastdagi tugma orqali qo'shing.");
        } else {
            for (ClientChatRole r : roles.stream().limit(6).toList()) {
                String rid = r.id().toString().substring(0, 8);
                String who =
                        r.telegramUsername() != null
                                ? "@" + r.telegramUsername()
                                : "ID " + r.telegramUserId();
                String idLine =
                        r.telegramUserId() != null
                                ? " · ID: " + r.telegramUserId()
                                : " · ID kutilmoqda";
                String expLine =
                        r.expiresAt() != null
                                ? " · Muddati: " + SHORT_DT.format(r.expiresAt())
                                : " · Cheksiz";
                String statusBadge =
                        r.isPendingClaim() && r.status() == ClientRoleStatus.ACTIVE
                                ? "⏳ Kutilmoqda"
                                : (r.status() == ClientRoleStatus.ACTIVE ? "Faol" : "Bekor");
                sb.append("• [")
                        .append(statusBadge)
                        .append("] ")
                        .append(who)
                        .append(" — ")
                        .append(ClientBotMenuService.roleUz(r.role()))
                        .append(idLine)
                        .append(expLine)
                        .append('\n');
                if (r.status() == ClientRoleStatus.ACTIVE) {
                    if (r.isPendingClaim()) {
                        rows.add(
                                List.of(
                                        cb("🔄 Rol", MENU_TENANTS, "rtog:" + cid + ":" + rid),
                                        cb(
                                                "⏳ +30k",
                                                MENU_TENANTS,
                                                "exp:" + cid + ":" + rid + ":30"),
                                        cb("🚫 Olish", MENU_TENANTS, "rev:" + cid + ":" + rid)));
                    } else {
                        rows.add(
                                List.of(
                                        cb(
                                                "🔑 Kod " + truncateLabel(who, 10),
                                                MENU_TENANTS,
                                                "code:" + cid + ":" + rid),
                                        cb("🔄 Rol", MENU_TENANTS, "rtog:" + cid + ":" + rid)));
                        rows.add(
                                List.of(
                                        cb(
                                                "⏳ +30 kun",
                                                MENU_TENANTS,
                                                "exp:" + cid + ":" + rid + ":30"),
                                        cb(
                                                "🚫 Ruxsatni olish",
                                                MENU_TENANTS,
                                                "rev:" + cid + ":" + rid)));
                    }
                }
            }
        }
        rows.add(
                List.of(
                        cb("⬅️ Guruhlar", MENU_TENANTS, "chats:0"),
                        cb("🏠 Bosh menyu", MENU_HOME, "home")));
        return new View(sb.toString().trim(), rows);
    }

    // =========================================================================
    // Multi-Step Prompt Input Handlers
    // =========================================================================

    private boolean handleSetGroupInput(AdminChatCommandEvent event, String text) {
        if (event.forwardedChatId() != null) {
            return groupControl.requestGroupTarget(
                    String.valueOf(event.forwardedChatId()),
                    event.actorTelegramUserId(),
                    event.actorUsername(),
                    event.forwardedChatTitle(),
                    event.forwardedChatType());
        }
        String token = text.split("\\s+")[0];
        return groupControl.requestGroupTarget(
                token, event.actorTelegramUserId(), event.actorUsername(), null, null);
    }

    private boolean handleAddSourceInput(AdminChatCommandEvent event, String text) {
        if (event.forwardedChatId() != null) {
            long chatId = event.forwardedChatId();
            if (monitoredGroupProvider.isMonitored(chatId)) {
                notificationPort.sendToAdminChat(
                        "Bu asosiy guruh, u allaqachon kuzatilmoqda. Tashqi manba sifatida boshqa"
                                + " guruh yoki kanal qo'shiladi.",
                        List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "sources"))));
                return false;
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
            return true;
        }

        String[] parts = text.split("\\s+", 2);
        String target = parts[0];
        String explicitTitle = parts.length > 1 ? parts[1].trim() : null;
        Long chatId = tryParseLong(target);
        if (chatId != null) {
            if (chatId >= 0) {
                notificationPort.sendToAdminChat(
                        "Guruh/kanal chatId manfiy son bo'lishi kerak (masalan: -1001234567890).",
                        List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "sources"))));
                return false;
            }
            if (monitoredGroupProvider.isMonitored(chatId)) {
                notificationPort.sendToAdminChat(
                        "Bu asosiy guruh, u allaqachon kuzatilmoqda. Boshqa manba kiriting.",
                        List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "sources"))));
                return false;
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
            return true;
        }

        Optional<PublicChatInfo> lookedUp = publicChatLookupPort.lookupPublicChat(target);
        if (lookedUp.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Ommaviy manba topilmadi ("
                            + target
                            + "). Raqamli chatId yuboring yoki o'sha kanaldan xabar forward qiling.",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "sources"))));
            return false;
        }
        PublicChatInfo info = lookedUp.get();
        if (monitoredGroupProvider.isMonitored(info.chatId())) {
            notificationPort.sendToAdminChat(
                    "Bu asosiy guruh, u allaqachon kuzatilmoqda. Boshqa manba kiriting.",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "sources"))));
            return false;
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
        return true;
    }

    private boolean handleWhitelistAddInput(AdminChatCommandEvent event, String text) {
        String[] parts = text.split("\\s+", 2);
        Optional<Long> targetId = resolveUserId(parts[0]);
        if (targetId.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Foydalanuvchi bazada topilmadi: " + parts[0],
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "whitelist"))));
            return false;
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
                List.of(List.of(cb("✅ Oq ro'yxat", MENU_WHITELIST, "view:0"))));
        return added;
    }

    private boolean handleWhitelistRemoveInput(AdminChatCommandEvent event, String text) {
        String target = text.split("\\s+")[0];
        Optional<Long> targetId = resolveUserId(target);
        if (targetId.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Foydalanuvchi topilmadi: " + target,
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "whitelist"))));
            return false;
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
                List.of(List.of(cb("✅ Oq ro'yxat", MENU_WHITELIST, "view:0"))));
        return true;
    }

    private boolean handleTenantAddClientInput(
            AdminChatCommandEvent event, String chatPrefix, String text) {
        if (clientRolesService == null || chatPrefix == null) {
            return true;
        }
        Optional<MonitoredChat> chatOpt = findChatByPrefix(chatPrefix);
        if (chatOpt.isEmpty()) {
            notificationPort.sendToAdminChat("Chat topilmadi.");
            return true;
        }
        String[] parts = text.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isBlank()) {
            notificationPort.sendToAdminChat(
                    "@username yoki musbat Telegram ID kiriting (masalan: @Shuhrat_373 ADMIN).",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tenants"))));
            return false;
        }
        String target = parts[0].trim();
        uz.chustpop.antiuserbot.admin.domain.ClientRoleType role =
                parts.length >= 2 && "VIEWER".equalsIgnoreCase(parts[1])
                        ? uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_VIEWER
                        : uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN;
        MonitoredChat chat = chatOpt.get();
        String cid = chat.id().toString().substring(0, 8);
        String actorName = event.actorUsername() != null ? "@" + event.actorUsername() : "owner";

        Long userId = tryParseLong(target);
        if (userId != null) {
            if (userId <= 0) {
                notificationPort.sendToAdminChat(
                        "Musbat Telegram ID yoki @username kiriting (masalan: @Shuhrat_373 ADMIN).",
                        List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tenants"))));
                return false;
            }
            clientRolesService.assignRole(
                    chat.id(),
                    userId,
                    null,
                    null,
                    role,
                    event.actorTelegramUserId(),
                    actorName,
                    "OWNER",
                    null);
            notificationPort.sendToAdminChat(
                    "✅ Mijoz biriktirildi: ID "
                            + userId
                            + " ("
                            + role.name()
                            + ") — "
                            + chat.title(),
                    List.of(List.of(cb("👤 Mijozlar", MENU_TENANTS, "cl:" + cid))));
            return true;
        }

        // @username (with or without leading '@')
        String cleaned = target.startsWith("@") ? target.substring(1) : target;
        if (!cleaned.matches("[A-Za-z][A-Za-z0-9_]{3,31}")) {
            notificationPort.sendToAdminChat(
                    "Noto'g'ri @username yoki ID. Masalan: @Shuhrat_373 ADMIN yoki 123456789 VIEWER.",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tenants"))));
            return false;
        }
        Optional<MemberSnapshot> knownMember = memberQueryPort.findByUsername(cleaned);
        if (knownMember.isPresent()) {
            MemberSnapshot m = knownMember.get();
            clientRolesService.assignRole(
                    chat.id(),
                    m.telegramUserId(),
                    cleaned,
                    m.firstName(),
                    role,
                    event.actorTelegramUserId(),
                    actorName,
                    "OWNER",
                    null);
            notificationPort.sendToAdminChat(
                    "✅ Mijoz biriktirildi: @"
                            + cleaned
                            + " (ID: "
                            + m.telegramUserId()
                            + ", "
                            + role.name()
                            + ") — "
                            + chat.title(),
                    List.of(List.of(cb("👤 Mijozlar", MENU_TENANTS, "cl:" + cid))));
            return true;
        }

        clientRolesService.assignRoleByUsername(
                chat.id(),
                cleaned,
                null,
                role,
                event.actorTelegramUserId(),
                actorName,
                "OWNER",
                null);
        String botUser = groupAccessPort.botUsername().orElse(DEFAULT_BOT_USERNAME);
        notificationPort.sendToAdminChat(
                "⏳ Mijoz biriktirildi (username bo'yicha): @"
                        + cleaned
                        + " ("
                        + role.name()
                        + ") — "
                        + chat.title()
                        + "\n\n@"
                        + cleaned
                        + " shaxsiy chatda @"
                        + botUser
                        + " ga /start bosishi bilanoq uning Telegram ID si avtomatik bog'lanadi va"
                        + " boshqaruv menyusi ochiladi.",
                List.of(List.of(cb("👤 Mijozlar", MENU_TENANTS, "cl:" + cid))));
        return true;
    }

    private boolean handleTdlibSecretInput(
            AdminChatCommandEvent event, String secret, boolean isOtp) {
        if (event.messageId() != null) {
            notificationPort.deleteMessage(event.chatId(), event.messageId());
        }
        if (secret.isBlank()) {
            notificationPort.sendToAdminChat(
                    "Bo'sh qiymat qabul qilinmadi.",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "tdlib"))));
            return false;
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
        return true;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void renderEdited(TelegramCallbackReceivedEvent event, View view) {
        View localized = localizeView(event.fromTelegramUserId(), view);
        notificationPort.editChatMessage(
                event.chatId(), event.messageId(), localized.text(), localized.buttons());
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

    private NoticeButton cb(String text, char action, String payload) {
        return NoticeButton.callback(text, callbackTokens.signAdminCallback(action, payload));
    }

    private List<NoticeButton> navFooter(char refreshAction, String refreshPayload) {
        return List.of(
                cb("🔄 Yangilash", refreshAction, refreshPayload),
                cb("⬅️ Bosh menyu", MENU_HOME, "home"));
    }

    private void setPrompt(long chatId, long actorId, PromptKind kind) {
        setPrompt(chatId, actorId, kind, null);
    }

    private void setPrompt(long chatId, long actorId, PromptKind kind, String context) {
        Instant now = clock.instant();
        pendingPrompts.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
        pendingPrompts.put(
                new PromptKey(chatId, actorId),
                new PendingPrompt(kind, context, now.plus(PROMPT_TTL)));
    }

    private Optional<MonitoredChat> findChatByPrefix(String prefix) {
        if (monitoredChatPort == null || prefix == null || prefix.isBlank()) {
            return Optional.empty();
        }
        String lower = prefix.toLowerCase(Locale.ROOT);
        return monitoredChatPort.listAll().stream()
                .filter(c -> c.id().toString().startsWith(lower))
                .findFirst();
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

    private TdlibConnectionState resolveTdlibState(
            boolean configured,
            Optional<WorkerControlStatus> liveOpt,
            Optional<WorkerStatusView> dbOpt) {
        if (liveOpt.isPresent()) {
            WorkerControlStatus s = liveOpt.get();
            String rawAuth =
                    s.awaitingPassword() ? "PASSWORD" : (s.awaitingCode() ? "CODE" : s.authState());
            boolean healthy = "UP".equalsIgnoreCase(s.status());
            return TdlibConnectionState.resolve(configured, true, healthy, s.status(), rawAuth);
        }
        if (dbOpt.isPresent()) {
            WorkerStatusView w = dbOpt.get();
            return TdlibConnectionState.resolve(
                    configured,
                    true,
                    workerHeartbeatUseCase.isWorkerHealthy(),
                    w.status(),
                    w.authState());
        }
        return TdlibConnectionState.resolve(configured, false, false, null, null);
    }

    private String formatWorkerLine() {
        boolean configured = workerControlPort.isConfigured();
        Optional<WorkerControlStatus> liveOpt = workerControlPort.fetchStatus();
        Optional<WorkerStatusView> dbOpt = workerHeartbeatUseCase.latestStatus();
        TdlibConnectionState state =
                resolveTdlibState(configured || liveOpt.isPresent(), liveOpt, dbOpt);
        String stateText = BotTextCatalog.tdlibLabel(state, BotLanguage.UZL);
        if (liveOpt.isPresent()) {
            WorkerControlStatus s = liveOpt.get();
            return "Kuzatuv xizmati: "
                    + stateText
                    + (s.authState() != null && !s.authState().isBlank()
                            ? " (" + s.authState() + ")"
                            : "")
                    + (s.detail() != null && !s.detail().isBlank() ? " — " + s.detail() : "");
        }
        if (dbOpt.isPresent()) {
            WorkerStatusView w = dbOpt.get();
            return "Kuzatuv xizmati ("
                    + w.workerId()
                    + "): "
                    + stateText
                    + (w.authState() != null && !w.authState().isBlank()
                            ? " (" + w.authState() + ")"
                            : "")
                    + (w.detail() != null && !w.detail().isBlank() ? " — " + w.detail() : "")
                    + " [oxirgi signal: "
                    + SHORT_DT.format(w.lastHeartbeatAt())
                    + "]";
        }
        return "Kuzatuv xizmati: " + stateText;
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
                    + "\nℹ️ HTTPS domen ulangandan so'ng bu yerda to'g'ridan-to'g'ri ochish tugmasi"
                    + " chiqadi.";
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

    private static String riskLabelUz(String level) {
        if (level == null) {
            return "Noma’lum xavf";
        }
        return switch (level.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> "Juda yuqori xavf";
            case "HIGH" -> "Yuqori xavf";
            case "MEDIUM" -> "O‘rtacha xavf";
            case "LOW" -> "Past xavf";
            default -> level;
        };
    }

    private static String riskShortLabelUz(String level) {
        if (level == null) {
            return "Noma’lum";
        }
        return switch (level.toUpperCase(Locale.ROOT)) {
            case "CRITICAL" -> "Juda yuqori";
            case "HIGH" -> "Yuqori";
            case "MEDIUM" -> "O‘rtacha";
            case "LOW" -> "Past";
            default -> level;
        };
    }

    private static String memberStatusUz(String status) {
        if (status == null) {
            return "Noma’lum";
        }
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "MEMBER" -> "Faol";
            case "ADMIN", "CREATOR" -> "Admin";
            case "LEFT" -> "Chiqib ketgan";
            case "KICKED" -> "Bloklangan";
            case "RESTRICTED" -> "Cheklangan";
            case "UNKNOWN" -> "Noma’lum";
            default -> status;
        };
    }

    private static String chatTypeUz(String chatType) {
        if (chatType == null) {
            return "Guruh";
        }
        return switch (chatType.toUpperCase(Locale.ROOT)) {
            case "SUPERGROUP" -> "Superguruh";
            case "CHANNEL" -> "Kanal";
            case "GROUP" -> "Guruh";
            default -> chatType;
        };
    }

    // =========================================================================
    // Anti-Scraper Menu (Canaries, Forward Check, Leak Suspects, Watchlist)
    // =========================================================================

    private void handleAntiScraperMenu(TelegramCallbackReceivedEvent event, String payload) {
        if (antiScraperService == null) {
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Bu bo‘lim hozircha faol emas", true);
            return;
        }
        long actorId = event.fromTelegramUserId();
        boolean isOwner = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.OWNER;
        String p = payload != null ? payload : "menu";
        UUID activeChatId = resolvePrimaryActiveChatId();

        if ("insp".equals(p)) {
            setPrompt(event.chatId(), actorId, PromptKind.INSPECT_AD);
            notificationPort.answerCallback(event.callbackQueryId(), "Kartochkani yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "🔍 O‘g‘irlangan e’lonni tekshirish\n\n"
                                    + "Shubhali zakaz kartochkasini (masalan, raqobatchi bot yoki"
                                    + " yopiq guruhdan) shu chatga FORWARD qiling yoki matnini"
                                    + " yuboring.\n\n"
                                    + "Tizim asl xabar havolasi, tuzoq kodi, telefon yoki matn"
                                    + " o‘xshashligi bo‘yicha 1 soniyada tekshiradi.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "antiscraper")))));
            return;
        }
        if ("cadd".equals(p)) {
            setPrompt(event.chatId(), actorId, PromptKind.CANARY_CREATE);
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Tuzoq e’lon matnini yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "🪤 Yangi tuzoq e’lon yaratish\n\n"
                                    + "Real ko‘rinishdagi yo‘lovchi e’loni matnini yuboring"
                                    + " (ixtiyoriy oxiriga test SIM telefon raqamini qo‘shishingiz"
                                    + " mumkin).\n"
                                    + "Yoki tayyor matn uchun oddiygina: standart deb yozing.\n\n"
                                    + "Telefon raqami shifrlangan holda saqlanadi.",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "antiscraper")))));
            return;
        }
        if (p.startsWith("cexp:") && activeChatId != null) {
            String prefix = p.substring(5).toLowerCase(Locale.ROOT);
            antiScraperService.listCanaryTraps(activeChatId, 50).stream()
                    .filter(t -> t.id().toString().startsWith(prefix))
                    .findFirst()
                    .ifPresent(
                            t ->
                                    antiScraperService.expireCanaryTrap(
                                            activeChatId,
                                            t.id(),
                                            actorId,
                                            isOwner ? "OWNER" : "ADMIN"));
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Tuzoq muddati tugatildi", false);
            renderEdited(event, buildCanaryListView(activeChatId));
            return;
        }
        if ("can".equals(p)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(event, buildCanaryListView(activeChatId));
            return;
        }
        if ("sus".equals(p)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(event, buildLeakSuspectsView(activeChatId));
            return;
        }
        if ("wadd".equals(p)) {
            setPrompt(event.chatId(), actorId, PromptKind.WATCHLIST_ADD);
            notificationPort.answerCallback(event.callbackQueryId(), "Qoidani yuboring", false);
            renderEdited(
                    event,
                    new View(
                            "🚫 Bot qora ro‘yxatiga qo‘shish\n\n"
                                    + "@bot_nomi yoki kalit iborani yuboring:\n"
                                    + "• @misol_taxibot\n"
                                    + "• vip zakaz guruh",
                            List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "antiscraper")))));
            return;
        }
        if (p.startsWith("wtog:") && activeChatId != null) {
            String prefix = p.substring(5).toLowerCase(Locale.ROOT);
            antiScraperService.listWatchlist(activeChatId).stream()
                    .filter(w -> w.id().toString().startsWith(prefix))
                    .findFirst()
                    .ifPresent(
                            w -> {
                                try {
                                    antiScraperService.toggleWatchlistPattern(
                                            w.id(),
                                            isOwner ? null : activeChatId,
                                            !w.active(),
                                            actorId,
                                            isOwner ? "OWNER" : "ADMIN");
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(),
                                            w.active() ? "To‘xtatildi" : "Yoqildi",
                                            false);
                                } catch (IllegalArgumentException ex) {
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(), ex.getMessage(), true);
                                }
                            });
            renderEdited(event, buildWatchlistView(activeChatId));
            return;
        }
        if (p.startsWith("wdel:") && activeChatId != null) {
            String prefix = p.substring(5).toLowerCase(Locale.ROOT);
            antiScraperService.listWatchlist(activeChatId).stream()
                    .filter(w -> w.id().toString().startsWith(prefix))
                    .findFirst()
                    .ifPresent(
                            w -> {
                                try {
                                    antiScraperService.deleteWatchlistPattern(
                                            w.id(),
                                            isOwner ? null : activeChatId,
                                            actorId,
                                            isOwner ? "OWNER" : "ADMIN");
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(), "O‘chirildi", false);
                                } catch (IllegalArgumentException ex) {
                                    notificationPort.answerCallback(
                                            event.callbackQueryId(), ex.getMessage(), true);
                                }
                            });
            renderEdited(event, buildWatchlistView(activeChatId));
            return;
        }
        if ("wl".equals(p)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(event, buildWatchlistView(activeChatId));
            return;
        }
        if ("xg".equals(p)) {
            if (!isOwner) {
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Bu bo‘lim faqat platforma egasi uchun.", true);
                return;
            }
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            renderEdited(event, buildCrossGroupView());
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildAntiScraperHubView(actorId));
    }

    private View buildAntiScraperHubView(long actorId) {
        UUID chatId = resolvePrimaryActiveChatId();
        boolean isOwner = isRealOwner(actorId) && previewRole(actorId) == PreviewRole.OWNER;
        int canaries =
                (chatId != null && antiScraperService != null)
                        ? (int)
                                antiScraperService.listCanaryTraps(chatId, 50).stream()
                                        .filter(t -> "ACTIVE".equals(t.status()))
                                        .count()
                        : 0;
        int watchlist =
                (chatId != null && antiScraperService != null)
                        ? (int)
                                antiScraperService.listWatchlist(chatId).stream()
                                        .filter(
                                                uz.chustpop.antiuserbot.admin.domain
                                                                .ScraperWatchlistPattern
                                                        ::active)
                                        .count()
                        : 0;
        String text =
                "🪤 O‘g‘irlanishga qarshi himoya markazi\n\n"
                        + "• Faol tuzoq e’lonlar: "
                        + canaries
                        + " ta\n"
                        + "• Faol qora ro‘yxat qoidalari: "
                        + watchlist
                        + " ta\n\n"
                        + "ℹ️ Telegram xabarni kim o‘qiganini bermaydi. Shuning uchun bu vositalar"
                        + " aniq dalil (havola, tuzoq, sizish kesishmasi va bot reklamasi) orqali"
                        + " yashirin akkauntlarni aniqlashga yordam beradi.";
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb("🔍 E’lonni tekshirish", MENU_ANTISCRAPER, "insp"),
                        cb("🪤 Tuzoq e’lonlar", MENU_ANTISCRAPER, "can")));
        rows.add(
                List.of(
                        cb("🕵️ Ehtimoliy nomzodlar", MENU_ANTISCRAPER, "sus"),
                        cb("🚫 Bot qora ro‘yxati", MENU_ANTISCRAPER, "wl")));
        if (isOwner) {
            rows.add(List.of(cb("🔗 Guruhlararo kesishma", MENU_ANTISCRAPER, "xg")));
        }
        rows.add(navFooter(MENU_ANTISCRAPER, "menu"));
        return new View(text, rows);
    }

    private View buildCanaryListView(UUID chatId) {
        if (chatId == null) {
            return new View(
                    "🪤 Avval kamida bitta faol guruh ulang.",
                    List.of(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
        }
        var traps = antiScraperService.listCanaryTraps(chatId, 10);
        StringBuilder sb = new StringBuilder("🪤 Tuzoq e’lonlar (" + traps.size() + " ta)\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("➕ Yangi tuzoq e’lon", MENU_ANTISCRAPER, "cadd")));
        if (traps.isEmpty()) {
            sb.append("Hozircha tuzoq e’lon yaratilmagan.");
        } else {
            for (var t : traps) {
                String st =
                        switch (t.status()) {
                            case "TRIGGERED" -> "🔴 Ushlangan";
                            case "EXPIRED" -> "⚪ Tugagan";
                            default -> "🟢 Faol";
                        };
                sb.append("• #").append(t.canaryCode()).append(" — ").append(st);
                if (t.leakDelaySeconds() != null) {
                    sb.append(" (").append(t.leakDelaySeconds()).append(" soniyada)");
                }
                sb.append('\n');
                if ("ACTIVE".equals(t.status())) {
                    String sid = t.id().toString().substring(0, 8);
                    rows.add(
                            List.of(
                                    cb(
                                            "⌛ Tugatish: #" + t.canaryCode(),
                                            MENU_ANTISCRAPER,
                                            "cexp:" + sid)));
                }
            }
        }
        rows.add(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu")));
        return new View(sb.toString(), rows);
    }

    private View buildLeakSuspectsView(UUID chatId) {
        if (chatId == null) {
            return new View(
                    "🕵️ Avval kamida bitta faol guruh ulang.",
                    List.of(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
        }
        var items = antiScraperService.findSuspectCandidates(chatId, 1, 10);
        StringBuilder sb =
                new StringBuilder(
                        "🕵️ Ehtimoliy yashirin akkauntlar (" + items.size() + " ta)\n\n");
        if (items.isEmpty()) {
            sb.append(
                    "Hozircha tasdiqlangan sizish oynasiga tushgan nomzodlar yo‘q.\n"
                            + "Shubhali kartochkani \"🔍 E’lonni tekshirish\" orqali yuboring.");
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
                        .append(" ta sizish · ")
                        .append(s.messageCount())
                        .append(" xabar\n   ID: ")
                        .append(s.telegramUserId())
                        .append('\n');
            }
            sb.append(
                    "\nℹ️ Bu bevosita isbot emas — tasdiqlangan sizish paytida yaqinda kirgan va"
                            + " deyarli yozmagan akkauntlar tekshiruv uchun ko‘rsatildi.");
        }
        return new View(
                sb.toString(),
                List.of(
                        List.of(cb("🔍 E’lonni tekshirish", MENU_ANTISCRAPER, "insp")),
                        List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
    }

    private View buildWatchlistView(UUID chatId) {
        if (chatId == null) {
            return new View(
                    "🚫 Avval kamida bitta faol guruh ulang.",
                    List.of(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
        }
        var items = antiScraperService.listWatchlist(chatId);
        StringBuilder sb =
                new StringBuilder("🚫 Bot va reklama qora ro‘yxati (" + items.size() + " ta)\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(List.of(cb("➕ Qoida qo‘shish", MENU_ANTISCRAPER, "wadd")));
        for (var w : items.stream().limit(8).toList()) {
            String sid = w.id().toString().substring(0, 8);
            sb.append(w.active() ? "🟢 " : "⏸ ")
                    .append(w.patternValue())
                    .append(" — ")
                    .append(w.label())
                    .append('\n');
            String shortVal = truncateLabel(w.patternValue(), 18);
            rows.add(
                    List.of(
                            cb(
                                    (w.active() ? "⏸ " : "▶️ ") + shortVal,
                                    MENU_ANTISCRAPER,
                                    "wtog:" + sid),
                            cb("🗑 O‘chirish", MENU_ANTISCRAPER, "wdel:" + sid)));
        }
        rows.add(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu")));
        return new View(sb.toString(), rows);
    }

    private View buildCrossGroupView() {
        if (monitoredChatPort == null) {
            return new View(
                    "🔗 Bu bo‘lim hozircha mavjud emas.",
                    List.of(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
        }
        List<UUID> activeIds =
                monitoredChatPort.listByStatus(MonitoredChatStatus.ACTIVE).stream()
                        .map(MonitoredChat::id)
                        .toList();
        if (activeIds.size() < 2) {
            return new View(
                    "🔗 Guruhlararo kesishma\n\n"
                            + "Kesishma tahlili uchun kamida 2 ta faol guruh/kanal kerak.\n"
                            + "Hozir faol: "
                            + activeIds.size()
                            + " ta.",
                    List.of(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
        }
        var items = antiScraperService.findCrossGroupSuspects(activeIds, 10);
        StringBuilder sb =
                new StringBuilder("🔗 Guruhlararo jim akkauntlar (" + items.size() + " ta)\n\n");
        if (items.isEmpty()) {
            sb.append("2 va undan ortiq faol guruhda bir vaqtda jim o‘tirgan akkaunt topilmadi.");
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
                        .append(s.sharedChatCount())
                        .append(" ta guruhda (0 xabar)\n   ID: ")
                        .append(s.telegramUserId())
                        .append('\n');
            }
            sb.append(
                    "\nℹ️ Bu bevosita isbot emas — bir nechta guruhda hech qachon yozmaydigan"
                            + " akkauntlar tekshiruv uchun ko‘rsatildi.");
        }
        return new View(sb.toString(), List.of(List.of(cb("⬅️ Orqaga", MENU_ANTISCRAPER, "menu"))));
    }

    private boolean handleInspectAdInput(AdminChatCommandEvent event, String text) {
        UUID chatId = resolvePrimaryActiveChatId();
        if (chatId == null || antiScraperService == null) {
            notificationPort.sendToChat(event.chatId(), "Avval kamida bitta faol guruh ulang.");
            return true;
        }
        if (text.isBlank()) {
            notificationPort.sendToChat(
                    event.chatId(),
                    "Matn bo‘sh. Shubhali kartochkani yuboring.",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "antiscraper"))));
            return false;
        }
        boolean isOwner = isRealOwner(event.actorTelegramUserId());
        var res =
                antiScraperService.inspectSuspectedAd(
                        chatId, text, event.actorTelegramUserId(), isOwner ? "OWNER" : "ADMIN");
        StringBuilder sb = new StringBuilder();
        sb.append(res.matched() ? "✅ " : "ℹ️ ").append(res.summaryUz()).append("\n\n");
        if (res.originalTelegramMessageId() != null) {
            sb.append("Asl xabar ID: #").append(res.originalTelegramMessageId()).append('\n');
        }
        if (res.originalAuthorUsername() != null || res.originalAuthorTelegramId() != null) {
            sb.append("Muallif: ")
                    .append(
                            res.originalAuthorUsername() != null
                                    ? "@" + res.originalAuthorUsername()
                                    : res.originalAuthorDisplayName())
                    .append(
                            res.originalAuthorTelegramId() != null
                                    ? " (ID: " + res.originalAuthorTelegramId() + ")"
                                    : "")
                    .append('\n');
        }
        if (res.matched()) {
            sb.append("O‘g‘irlanish vaqti farqi: ").append(res.delaySeconds()).append(" soniya\n");
        }
        if (!res.silentJoinersAtLeak().isEmpty()) {
            sb.append("\n🕵️ Shu paytda yaqinda kirgan jim akkauntlar:\n");
            for (var j : res.silentJoinersAtLeak().stream().limit(5).toList()) {
                sb.append("• ID ")
                        .append(j.telegramUserId())
                        .append(j.username() != null ? " (@" + j.username() + ")" : "")
                        .append(" — ")
                        .append(j.messageCount())
                        .append(" xabar\n");
            }
        }
        notificationPort.sendToChat(
                event.chatId(),
                sb.toString(),
                List.of(List.of(cb("🪤 Himoya markazi", MENU_ANTISCRAPER, "menu"))));
        return true;
    }

    private boolean handleCanaryCreateInput(AdminChatCommandEvent event, String text) {
        UUID chatId = resolvePrimaryActiveChatId();
        if (chatId == null || antiScraperService == null) {
            notificationPort.sendToChat(event.chatId(), "Avval kamida bitta faol guruh ulang.");
            return true;
        }
        String customBody = "standart".equalsIgnoreCase(text.trim()) ? null : text.trim();
        String phone = null;
        if (customBody != null) {
            var matcher =
                    java.util.regex.Pattern.compile(
                                    "(\\+?998[\\s\\-()]*\\d{2}[\\s\\-()]*\\d{3}[\\s\\-()]*\\d{2}[\\s\\-()]*\\d{2})")
                            .matcher(customBody);
            if (matcher.find()) {
                phone = matcher.group(1);
                customBody = customBody.replace(phone, "").trim();
            }
        }
        boolean isOwner = isRealOwner(event.actorTelegramUserId());
        var trap =
                antiScraperService.createCanaryTrap(
                        chatId,
                        customBody,
                        phone,
                        "Bot orqali yaratilgan",
                        event.actorTelegramUserId(),
                        isOwner ? "OWNER" : "ADMIN");
        notificationPort.sendToChat(
                event.chatId(),
                "🪤 Tuzoq e’lon tayyor! (#"
                        + trap.canaryCode()
                        + ")\n\n"
                        + "Quyidagi matnni guruhga joylang. Qayergadir sizib chiqsa, uni \"🔍"
                        + " E’lonni tekshirish\" orqali yuboring:\n\n"
                        + trap.messageText(),
                List.of(List.of(cb("🪤 Tuzoq e’lonlar", MENU_ANTISCRAPER, "can"))));
        return true;
    }

    private boolean handleWatchlistAddInput(AdminChatCommandEvent event, String text) {
        UUID chatId = resolvePrimaryActiveChatId();
        if (chatId == null || antiScraperService == null) {
            notificationPort.sendToChat(event.chatId(), "Avval kamida bitta faol guruh ulang.");
            return true;
        }
        String cleaned = text.trim();
        if (cleaned.length() < 3) {
            notificationPort.sendToChat(
                    event.chatId(),
                    "Kamida 3 ta belgi kiriting.",
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "antiscraper"))));
            return false;
        }
        String type = cleaned.startsWith("@") ? "BOT_USERNAME" : "TEXT_PHRASE";
        boolean isOwner = isRealOwner(event.actorTelegramUserId());
        try {
            var added =
                    antiScraperService.addWatchlistPattern(
                            isOwner ? null : chatId,
                            type,
                            cleaned,
                            cleaned,
                            type.equals("BOT_USERNAME") ? "HIGH" : "MEDIUM",
                            event.actorTelegramUserId(),
                            isOwner ? "OWNER" : "ADMIN");
            notificationPort.sendToChat(
                    event.chatId(),
                    "✅ Qora ro‘yxatga qo‘shildi: " + added.patternValue(),
                    List.of(List.of(cb("🚫 Bot qora ro‘yxati", MENU_ANTISCRAPER, "wl"))));
            return true;
        } catch (IllegalArgumentException ex) {
            notificationPort.sendToChat(
                    event.chatId(),
                    ex.getMessage(),
                    List.of(List.of(cb("❌ Bekor qilish", PROMPT_CANCEL, "antiscraper"))));
            return false;
        }
    }

    private UUID resolvePrimaryActiveChatId() {
        if (monitoredChatPort == null) {
            return null;
        }
        return monitoredChatPort.listByStatus(MonitoredChatStatus.ACTIVE).stream()
                .map(MonitoredChat::id)
                .findFirst()
                .orElse(null);
    }

    private void handlePremiumMenu(TelegramCallbackReceivedEvent event, String payload) {
        long actorId = event.fromTelegramUserId();
        if (!isRealOwner(actorId) || premiumSubscriptionService == null) {
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Bu bo'lim faqat platforma egasi uchun", true);
            return;
        }
        String p = payload != null ? payload : "list";
        if (p.startsWith("apr:") || p.startsWith("rej:")) {
            boolean approve = p.startsWith("apr:");
            String shortId = p.substring(4);
            Optional<PremiumRequest> match =
                    premiumSubscriptionService.listAllRequests(null, 100).stream()
                            .filter(r -> r.id().toString().startsWith(shortId))
                            .findFirst();
            if (match.isEmpty()) {
                notificationPort.answerCallback(event.callbackQueryId(), "So'rov topilmadi", true);
                renderEdited(event, buildPremiumMenuView());
                return;
            }
            PremiumRequest target = match.get();
            premiumSubscriptionService.reviewRequest(
                    target.id(),
                    target.version(),
                    approve ? PremiumRequestStatus.APPROVED : PremiumRequestStatus.REJECTED,
                    actorId,
                    event.fromUsername() != null ? "@" + event.fromUsername() : "owner-" + actorId,
                    approve ? "Telegram Bot orqali tasdiqlandi" : "Telegram Bot orqali rad etildi",
                    approve,
                    30,
                    true);
            notificationPort.answerCallback(
                    event.callbackQueryId(),
                    approve ? "Tasdiqlandi va 30 kun faollashtirildi" : "So'rov rad etildi",
                    false);
            renderEdited(event, buildPremiumMenuView());
            return;
        }
        notificationPort.answerCallback(event.callbackQueryId(), "", false);
        renderEdited(event, buildPremiumMenuView());
    }

    private View buildPremiumMenuView() {
        List<PremiumRequest> pending =
                premiumSubscriptionService.listAllRequests(PremiumRequestStatus.PENDING, 10);
        List<Subscription> activeSubs =
                premiumSubscriptionService.listAllSubscriptions(SubscriptionStatus.ACTIVE, 10);
        StringBuilder sb = new StringBuilder();
        sb.append("💎 Premium so'rovlar va Obunalar\n\n");
        sb.append("📥 Kutilayotgan so'rovlar: ").append(pending.size()).append("\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (pending.isEmpty()) {
            sb.append("  Hozircha yangi so'rov yo'q.\n");
        } else {
            int i = 1;
            for (PremiumRequest req : pending.stream().limit(5).toList()) {
                String who =
                        req.requesterUsername() != null && !req.requesterUsername().isBlank()
                                ? "@" + req.requesterUsername()
                                : "ID " + req.requesterTelegramId();
                String kind = "AUDIT".equals(req.requestType()) ? "Audit" : "Premium";
                sb.append(i++)
                        .append(") ")
                        .append(who)
                        .append(" · ")
                        .append(kind)
                        .append(" (")
                        .append(SHORT_DT.format(req.createdAt()))
                        .append(")\n");
                String sid = req.id().toString().substring(0, 8);
                rows.add(
                        List.of(
                                cb(
                                        "✅ " + truncateLabel(who, 14) + " (30k)",
                                        MENU_PREMIUM,
                                        "apr:" + sid),
                                cb("❌ Rad etish", MENU_PREMIUM, "rej:" + sid)));
            }
        }
        sb.append("\n⭐ Faol obunalar: ").append(activeSubs.size()).append("\n");
        for (Subscription sub : activeSubs.stream().limit(5).toList()) {
            String owner =
                    sub.ownerUsername() != null && !sub.ownerUsername().isBlank()
                            ? "@" + sub.ownerUsername()
                            : "ID " + sub.ownerTelegramId();
            String until = sub.endsAt() != null ? SHORT_DT.format(sub.endsAt()) : "muddatsiz";
            sb.append("• ")
                    .append(owner)
                    .append(" — ")
                    .append(sub.planCode())
                    .append(" (")
                    .append(until)
                    .append(" gacha)\n");
        }
        sb.append("\nTo'liq boshqaruv (uzaytirish, to'xtatish) Web Boshqaruv Panelida ham mavjud.");
        rows.add(navFooter(MENU_PREMIUM, "list"));
        return new View(sb.toString(), rows);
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

    private record PendingPrompt(PromptKind kind, String context, Instant expiresAt) {}

    private enum PromptKind {
        SET_GROUP,
        ADD_SOURCE,
        WHITELIST_ADD,
        WHITELIST_REMOVE,
        TDLIB_CODE,
        TDLIB_PASSWORD,
        TENANT_ADD_CLIENT,
        INSPECT_AD,
        CANARY_CREATE,
        WATCHLIST_ADD
    }
}
