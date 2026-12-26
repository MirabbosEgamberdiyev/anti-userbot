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
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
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

    private final Map<Long, ClientPrompt> prompts = new ConcurrentHashMap<>();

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
    }

    public boolean hasActiveAccess(long telegramUserId) {
        return !authorizationService.findActiveClientRoles(telegramUserId).isEmpty();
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
                            View view = buildHubView(chat, primary, roles.size() > 1);
                            notificationPort.sendToChat(
                                    telegramUserId, view.text(), view.buttons());
                        });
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
        prompts.remove(event.actorTelegramUserId());
        Optional<ClientChatRole> roleOpt =
                authorizationService.findEffectiveClientRole(
                        prompt.monitoredChatId(), event.actorTelegramUserId());
        if (roleOpt.isEmpty() || roleOpt.get().role() != ClientRoleType.CLIENT_ADMIN) {
            notificationPort.sendToChat(
                    event.chatId(), "⛔ Sizning bu guruhdagi boshqaruv ruxsatingiz bekor qilingan.");
            return true;
        }
        String text = event.text() != null ? event.text().trim() : "";
        String actorName =
                event.actorUsername() != null
                        ? "@" + event.actorUsername()
                        : String.valueOf(event.actorTelegramUserId());

        switch (prompt.kind()) {
            case ADD_NOTE -> {
                if (text.isBlank()) {
                    notificationPort.sendToChat(event.chatId(), "Izoh bo'sh bo'lishi mumkin emas.");
                    return true;
                }
                memberDirectoryPort.addNote(
                        prompt.monitoredChatId(),
                        prompt.targetUserId(),
                        event.actorTelegramUserId(),
                        actorName,
                        text);
                notificationPort.sendToChat(
                        event.chatId(),
                        "✅ Izoh saqlandi (ID: " + prompt.targetUserId() + ").",
                        List.of(
                                List.of(
                                        cb(
                                                "👤 A'zo kartochkasi",
                                                "d:"
                                                        + shortId(prompt.monitoredChatId())
                                                        + ":"
                                                        + prompt.targetUserId()))));
            }
            case ADD_SOURCE -> handleAddClientSource(event, prompt.monitoredChatId(), text);
            case SET_ALERT_CHAT -> {
                Long targetChat =
                        event.forwardedChatId() != null
                                ? event.forwardedChatId()
                                : tryParseLong(text);
                if (targetChat == null) {
                    notificationPort.sendToChat(
                            event.chatId(),
                            "Noto'g'ri chat ID. Raqamli ID yuboring yoki chatdan xabar forward"
                                    + " qiling.");
                    return true;
                }
                monitoredChatPort.updateSettings(
                        prompt.monitoredChatId(), null, targetChat, null, null, Optional.empty());
                notificationPort.sendToChat(
                        event.chatId(),
                        "✅ Alert chati yangilandi: " + targetChat,
                        List.of(
                                List.of(
                                        cb(
                                                "⬅️ Bosh menyu",
                                                "h:" + shortId(prompt.monitoredChatId())))));
            }
        }
        return true;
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
        String[] seg = payload.split(":");
        String cmd = seg[0];
        if ("sw".equals(cmd)) {
            notificationPort.answerCallback(event.callbackQueryId(), "", false);
            render(event, buildChatSwitcherView(roles));
            return;
        }
        if ("q".equals(cmd)) {
            prompts.remove(userId);
            notificationPort.answerCallback(event.callbackQueryId(), "Bekor qilindi", false);
            ClientChatRole primary = roles.getFirst();
            monitoredChatPort
                    .findById(primary.monitoredChatId())
                    .ifPresent(c -> render(event, buildHubView(c, primary, roles.size() > 1)));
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
                render(event, buildHubView(chat, role, roles.size() > 1));
            }
            case "mem" -> {
                String filter = seg.length >= 3 ? seg[2] : "ALL";
                int page = seg.length >= 4 ? parseInt(seg[3], 0) : 0;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, buildMembersView(chat, filter, page));
            }
            case "sus" -> {
                String level = seg.length >= 3 ? seg[2] : "ALL";
                int page = seg.length >= 4 ? parseInt(seg[3], 0) : 0;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, buildSuspectsView(chat, level, page));
            }
            case "d" -> {
                Long tgId = seg.length >= 3 ? tryParseLong(seg[2]) : null;
                if (tgId == null) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Noto'g'ri ID", true);
                    return;
                }
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, buildMemberDetailView(chat, tgId, canWrite));
            }
            case "st" -> {
                int days = seg.length >= 3 ? parseInt(seg[2], 7) : 7;
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, buildStatsView(chat, days));
            }
            case "dg" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(event, buildDigestView(chat));
            }
            case "web" -> {
                notificationPort.answerCallback(event.callbackQueryId(), "Kod yaratildi", false);
                render(event, buildWebLoginView(userId, role.role(), chat.id()));
            }
            case "src" -> {
                if (!canWrite) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Faqat ko'rish rejimi", true);
                    return;
                }
                if (seg.length >= 3 && "add".equals(seg[2])) {
                    setPrompt(userId, PromptKind.ADD_SOURCE, chat.id(), 0L);
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Manbani yuboring", false);
                    render(
                            event,
                            new View(
                                    "📡 Yangi tashqi manba qo'shish ("
                                            + chat.title()
                                            + ")\n\n"
                                            + "@username, raqamli chatId (-100...) yuboring yoki"
                                            + " o'sha kanaldan xabar forward qiling.",
                                    List.of(List.of(cb("❌ Bekor qilish", "q")))));
                } else {
                    notificationPort.answerCallback(event.callbackQueryId(), "", false);
                    render(event, buildSourcesView(chat));
                }
            }
            case "al" -> {
                if (!canWrite) {
                    notificationPort.answerCallback(
                            event.callbackQueryId(), "Faqat ko'rish rejimi", true);
                    return;
                }
                setPrompt(userId, PromptKind.SET_ALERT_CHAT, chat.id(), 0L);
                notificationPort.answerCallback(event.callbackQueryId(), "Chat ID yuboring", false);
                render(
                        event,
                        new View(
                                "🔔 Alert chatini sozlash ("
                                        + chat.title()
                                        + ")\n\nJoriy alert chati: "
                                        + (chat.alertChatId() != null
                                                ? chat.alertChatId()
                                                : "o'zingiz")
                                        + "\n\nYangi chat ID yuboring (masalan: o'zingizning ID"
                                        + " ingiz yoki admin guruh ID si).",
                                List.of(List.of(cb("❌ Bekor qilish", "q")))));
            }
            case "nt" -> {
                if (!canWrite || seg.length < 3) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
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
                        new View(
                                "📝 Admin izohi qo'shish (Telegram ID: "
                                        + tgId
                                        + ")\n\nIzoh matnini yuboring (max 500 belgi):",
                                List.of(List.of(cb("❌ Bekor qilish", "q")))));
            }
            case "a" -> {
                // a:<shortChat>:<code:B|U|M1|M24|M168|UM|K|W|F>:<tgId>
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
                if ("W".equals(code) || "F".equals(code)) {
                    runClientModeration(event, chat, code, tgId);
                    return;
                }
                notificationPort.answerCallback(event.callbackQueryId(), "", false);
                render(
                        event,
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
                                                        "d:" + shortId(chat.id()) + ":" + tgId)))));
            }
            case "ok" -> {
                if (!canWrite || seg.length < 4) {
                    notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
                    return;
                }
                Long tgId = tryParseLong(seg[3]);
                if (tgId != null) {
                    runClientModeration(event, chat, seg[2], tgId);
                }
            }
            default -> notificationPort.answerCallback(event.callbackQueryId(), "", false);
        }
    }

    private void runClientModeration(
            TelegramCallbackReceivedEvent event, MonitoredChat chat, String code, long tgId) {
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
                                    "CLIENT_ADMIN",
                                    "Mijoz Bot menyusi orqali",
                                    false));
            notificationPort.answerCallback(event.callbackQueryId(), res.message(), !res.applied());
        } catch (RuntimeException ex) {
            log.warn("Client bot moderation failed: {}", LogSanitizer.describe(ex));
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Bajarilmadi: " + ex.getMessage(), true);
        }
        render(event, buildMemberDetailView(chat, tgId, true));
    }

    private void handleAddClientSource(
            AdminChatCommandEvent event, UUID monitoredChatId, String text) {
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
            notificationPort.sendToChat(
                    event.chatId(),
                    "✅ Manba qo'shildi: " + saved.title(),
                    List.of(List.of(cb("📡 Manbalar", "src:" + shortId(monitoredChatId)))));
            return;
        }
        String[] parts = text.split("\\s+", 2);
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
            notificationPort.sendToChat(
                    event.chatId(),
                    "✅ Manba qo'shildi: " + saved.title(),
                    List.of(List.of(cb("📡 Manbalar", "src:" + shortId(monitoredChatId)))));
            return;
        }
        Optional<PublicChatInfo> lookedUp = publicChatLookupPort.lookupPublicChat(parts[0]);
        if (lookedUp.isEmpty()) {
            notificationPort.sendToChat(
                    event.chatId(),
                    "Ommaviy manba topilmadi. Raqamli chatId (-100...) yuboring yoki xabar"
                            + " forward qiling.");
            return;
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
        notificationPort.sendToChat(
                event.chatId(),
                "✅ Manba qo'shildi: " + saved.title(),
                List.of(List.of(cb("📡 Manbalar", "src:" + shortId(monitoredChatId)))));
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
                        ? (chat.botCanBan() ? "✅ Admin (Ban users bor)" : "⚠️ Ban users yo'q")
                        : "⚠️ Admin emas";

        String text =
                "🛡 PosbonOnlineBot — Mijoz Boshqaruv Markazi\n\n"
                        + "📌 Chat: "
                        + chat.title()
                        + " ["
                        + chat.chatType()
                        + "]\n"
                        + "👤 Sizning rolingiz: "
                        + role.role().name()
                        + (canWrite ? " (To'liq boshqaruv)" : " (Faqat kuzatuv)")
                        + "\n🔑 Bot huquqi: "
                        + rights
                        + "\n\n👥 A'zolar: "
                        + ms.totalMembers()
                        + " jami · "
                        + ms.activeMembers()
                        + " faol · +"
                        + ms.joinedLast24h()
                        + " (24s)\n"
                        + "🔇 Muted: "
                        + ms.mutedMembers()
                        + " · 🚫 Banned: "
                        + ms.bannedMembers()
                        + " · 🚨 Shubhali: "
                        + ms.suspiciousMembers()
                        + "\n📊 24s alertlar: "
                        + d24.alertsTotal()
                        + " (CRIT: "
                        + d24.criticalAlerts()
                        + ", HIGH: "
                        + d24.highAlerts()
                        + ")\n\nBo'limni tanlang:";

        List<List<NoticeButton>> rows = new ArrayList<>();
        if (hasMultipleChats) {
            rows.add(List.of(cb("🔄 Guruhni tanlash", "sw")));
        }
        rows.add(
                List.of(
                        cb("👥 Barcha a'zolar", "mem:" + cid + ":ALL:0"),
                        cb("🚨 Shubhali a'zolar", "sus:" + cid + ":ALL:0")));
        rows.add(
                List.of(cb("📊 Statistika", "st:" + cid + ":7"), cb("📋 24s Digest", "dg:" + cid)));
        rows.add(List.of(cb("🌐 Web Panelga kirish", "web:" + cid)));
        if (canWrite) {
            rows.add(
                    List.of(
                            cb("📡 Tashqi manbalar", "src:" + cid),
                            cb("🔔 Alert chati", "al:" + cid)));
        }
        rows.add(List.of(cb("🔄 Yangilash", "h:" + cid)));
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
                            .map(r -> r.role().name())
                            .findFirst()
                            .orElse("");
            sb.append("• ").append(c.title()).append(" [").append(roleLabel).append("]\n");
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
        ChatMemberPage fetched =
                memberDirectoryPort.listMembers(
                        new MemberDirectoryFilter(
                                chat.id(), status, null, null, joinedHours, null, null, 50));
        List<ChatMemberSummary> all = fetched.items();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int p = Math.max(0, Math.min(page, totalPages - 1));
        String cid = shortId(chat.id());

        StringBuilder sb =
                new StringBuilder(
                        "👥 Barcha a'zolar — " + chat.title() + " (" + all.size() + ")\n");
        if (totalPages > 1) {
            sb.append("Sahifa ").append(p + 1).append('/').append(totalPages).append('\n');
        }
        sb.append('\n');

        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb(mark("Barchasi", "ALL".equals(filter)), "mem:" + cid + ":ALL:0"),
                        cb(mark("Faol", "ACTIVE".equals(filter)), "mem:" + cid + ":ACTIVE:0"),
                        cb(mark("24s", "NEW24".equals(filter)), "mem:" + cid + ":NEW24:0")));
        rows.add(
                List.of(
                        cb(
                                mark("Muted", "RESTRICTED".equals(filter)),
                                "mem:" + cid + ":RESTRICTED:0"),
                        cb(mark("Banned", "KICKED".equals(filter)), "mem:" + cid + ":KICKED:0"),
                        cb(mark("Chiqgan", "LEFT".equals(filter)), "mem:" + cid + ":LEFT:0")));

        if (all.isEmpty()) {
            sb.append("Bu filtrda a'zolar topilmadi.");
        } else {
            int start = p * PAGE_SIZE;
            int end = Math.min(all.size(), start + PAGE_SIZE);
            for (int i = start; i < end; i++) {
                ChatMemberSummary m = all.get(i);
                String who =
                        m.currentUsername() != null
                                ? "@" + m.currentUsername()
                                : (m.firstName() != null
                                        ? m.firstName()
                                        : "ID " + m.telegramUserId());
                sb.append(i + 1)
                        .append(") ")
                        .append(who)
                        .append(" [")
                        .append(m.membershipStatus())
                        .append("]")
                        .append(m.riskLevel() != null ? " · " + m.riskLevel() : "")
                        .append("\n   ID: ")
                        .append(m.telegramUserId())
                        .append(" · ")
                        .append(m.messageCount())
                        .append(" xabar\n");
                rows.add(
                        List.of(
                                cb(
                                        "👤 "
                                                + truncate(who, 22)
                                                + " ["
                                                + m.membershipStatus()
                                                + "]",
                                        "d:" + cid + ":" + m.telegramUserId())));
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

    private View buildSuspectsView(MonitoredChat chat, String level, int page) {
        String apiLevel = "ALL".equals(level) ? null : level;
        SuspiciousMemberPage fetched =
                detectionQueryPort.listSuspiciousMembersForChat(chat.id(), apiLevel, null, 50);
        List<SuspiciousMemberSummary> all = fetched.items();
        int totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int p = Math.max(0, Math.min(page, totalPages - 1));
        String cid = shortId(chat.id());

        StringBuilder sb =
                new StringBuilder(
                        "🚨 Shubhali a'zolar — " + chat.title() + " (" + all.size() + ")\n\n");
        List<List<NoticeButton>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        cb(mark("Barchasi", "ALL".equals(level)), "sus:" + cid + ":ALL:0"),
                        cb(mark("🔴 CRIT", "CRITICAL".equals(level)), "sus:" + cid + ":CRITICAL:0"),
                        cb(mark("🟠 HIGH", "HIGH".equals(level)), "sus:" + cid + ":HIGH:0"),
                        cb(mark("🔵 MED", "MEDIUM".equals(level)), "sus:" + cid + ":MEDIUM:0")));
        if (all.isEmpty()) {
            sb.append("Bu filtrda shubhali profillar topilmadi.");
        } else {
            int start = p * PAGE_SIZE;
            int end = Math.min(all.size(), start + PAGE_SIZE);
            for (int i = start; i < end; i++) {
                SuspiciousMemberSummary m = all.get(i);
                String who =
                        m.currentUsername() != null
                                ? "@" + m.currentUsername()
                                : "ID " + m.telegramUserId();
                sb.append(i + 1)
                        .append(") [")
                        .append(m.riskLevel())
                        .append(" ")
                        .append(m.riskScore())
                        .append("] ")
                        .append(who)
                        .append(" (ID: ")
                        .append(m.telegramUserId())
                        .append(")\n");
                rows.add(
                        List.of(
                                cb(
                                        truncate(who, 22) + " (" + m.riskScore() + ")",
                                        "d:" + cid + ":" + m.telegramUserId())));
            }
        }
        rows.add(List.of(cb("⬅️ Bosh menyu", "h:" + cid)));
        return new View(sb.toString().trim(), rows);
    }

    private View buildMemberDetailView(MonitoredChat chat, long tgId, boolean canWrite) {
        String cid = shortId(chat.id());
        Optional<ChatMemberSummary> summaryOpt =
                memberDirectoryPort.findMemberInChat(chat.id(), tgId);
        if (summaryOpt.isEmpty()) {
            return new View(
                    "A'zo ushbu guruhda topilmadi (ID: " + tgId + ").",
                    List.of(List.of(cb("⬅️ A'zolar", "mem:" + cid + ":ALL:0"))));
        }
        ChatMemberSummary m = summaryOpt.get();
        Optional<SuspiciousMemberDetail> detOpt =
                detectionQueryPort.getMemberDetailForChat(chat.id(), tgId);
        List<MemberNote> notes = memberDirectoryPort.listNotes(chat.id(), m.memberId(), 3);

        String fullName =
                ((m.firstName() != null ? m.firstName() : "")
                                + " "
                                + (m.lastName() != null ? m.lastName() : ""))
                        .trim();
        StringBuilder sb = new StringBuilder();
        sb.append("👤 ").append(fullName.isEmpty() ? "(noma'lum)" : fullName).append('\n');
        sb.append("🆔 ID: ").append(m.telegramUserId()).append('\n');
        sb.append("🔗 Username: ")
                .append(m.currentUsername() != null ? "@" + m.currentUsername() : "(yo'q)")
                .append('\n');
        sb.append("📌 Holat: ")
                .append(m.membershipStatus())
                .append(m.whitelisted() ? " · ✅ Oq ro'yxat" : "")
                .append("\n💬 Xabarlar: ")
                .append(m.messageCount())
                .append('\n');
        if (m.joinedAt() != null) {
            sb.append("📅 Qo'shilgan: ").append(SHORT_DT.format(m.joinedAt())).append('\n');
        }
        if (m.mutedUntil() != null) {
            sb.append("🔇 Mute tugashi: ").append(SHORT_DT.format(m.mutedUntil())).append('\n');
        }
        if (m.riskLevel() != null) {
            sb.append("🚨 Risk: ")
                    .append(m.riskLevel())
                    .append(" (")
                    .append(m.riskScore())
                    .append("/100)\n");
        }
        if (detOpt.isPresent() && !detOpt.get().evidences().isEmpty()) {
            sb.append("\n🔎 Dalillar:\n");
            for (EvidenceView ev : detOpt.get().evidences().stream().limit(3).toList()) {
                sb.append("• [")
                        .append(ev.signalCode())
                        .append("] ")
                        .append(ev.summary())
                        .append('\n');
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
                rows.add(List.of(cb("🔓 UNBAN", "a:" + cid + ":U:" + tgId)));
            } else {
                rows.add(
                        List.of(
                                cb("🚫 BAN", "a:" + cid + ":B:" + tgId),
                                cb("👢 KICK", "a:" + cid + ":K:" + tgId)));
                if ("RESTRICTED".equalsIgnoreCase(m.membershipStatus())) {
                    rows.add(List.of(cb("🔊 UNMUTE", "a:" + cid + ":UM:" + tgId)));
                } else {
                    rows.add(
                            List.of(
                                    cb("🔇 Mute 1s", "a:" + cid + ":M1:" + tgId),
                                    cb("🔇 Mute 24s", "a:" + cid + ":M24:" + tgId),
                                    cb("🔇 Mute 7k", "a:" + cid + ":M168:" + tgId)));
                }
            }
            rows.add(
                    List.of(
                            cb("👁 Kuzatish", "a:" + cid + ":W:" + tgId),
                            cb("✅ Oq ro'yxat", "a:" + cid + ":F:" + tgId),
                            cb("📝 Izoh", "nt:" + cid + ":" + tgId)));
        }
        rows.add(
                List.of(
                        cb("⬅️ A'zolar", "mem:" + cid + ":ALL:0"),
                        cb("🏠 Bosh menyu", "h:" + cid)));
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
                        "📊 %s — %s statistika:\n\n"
                                + "• A'zolar: %d jami · %d faol · +%d (24s)\n"
                                + "• Muted: %d | Banned: %d | Chiqgan: %d\n"
                                + "• Alertlar: %d (CRIT: %d, HIGH: %d)\n"
                                + "• BAN qarorlari: %d | Xato (FP): %d (%.1f%%)",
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
        StringBuilder sb = new StringBuilder("📋 24s MEDIUM hisobot — " + chat.title() + "\n\n");
        if (med.items().isEmpty()) {
            sb.append("MEDIUM xavfli yangi holatlar yo'q.");
        } else {
            for (SuspiciousMemberSummary m : med.items()) {
                sb.append("• ID ")
                        .append(m.telegramUserId())
                        .append(
                                m.currentUsername() != null
                                        ? " (@" + m.currentUsername() + ")"
                                        : "")
                        .append(" — ball ")
                        .append(m.riskScore())
                        .append('\n');
            }
        }
        return new View(sb.toString().trim(), List.of(List.of(cb("⬅️ Bosh menyu", "h:" + cid))));
    }

    private View buildSourcesView(MonitoredChat chat) {
        List<ExternalSourceView> list = externalSourcesUseCase.listForChat(chat.id());
        String cid = shortId(chat.id());
        StringBuilder sb =
                new StringBuilder(
                        "📡 Tashqi manbalar — " + chat.title() + " (" + list.size() + ")\n\n");
        if (list.isEmpty()) {
            sb.append("Hozircha bu guruh uchun tashqi manba qo'shilmagan.");
        } else {
            for (ExternalSourceView s : list) {
                sb.append("• [")
                        .append(s.status())
                        .append("] ")
                        .append(s.title())
                        .append(" (")
                        .append(s.telegramChatId())
                        .append(")\n");
            }
        }
        return new View(
                sb.toString().trim(),
                List.of(
                        List.of(cb("➕ Manba qo'shish", "src:" + cid + ":add")),
                        List.of(cb("⬅️ Bosh menyu", "h:" + cid))));
    }

    private View buildWebLoginView(long userId, ClientRoleType role, UUID chatId) {
        IssuedCode issued = authService.issueOneTimeCode(userId, role.name());
        String base = properties.telegram().adminPanelBaseUrl();
        boolean isHttps = isPublicHttps(base);
        String addrLine =
                isHttps
                        ? "\nManzil: " + base.trim()
                        : (base != null && !base.isBlank()
                                ? "\nManzil: "
                                        + base.trim()
                                        + "\nℹ️ Inline tugma uchun HTTPS domen ulanadi."
                                : "\nManzil: /admin/");
        List<List<NoticeButton>> rows = new ArrayList<>();
        if (isHttps) {
            rows.add(List.of(NoticeButton.link("🌐 Web Panelni ochish", base.trim())));
        }
        rows.add(List.of(cb("⬅️ Bosh menyu", "h:" + shortId(chatId))));
        return new View(
                "🌐 Web Admin Panel — 1 martalik kirish kodi\n\n"
                        + "Kod: "
                        + issued.code()
                        + "\nRol: "
                        + issued.role()
                        + "\nAmal qilish muddati: "
                        + properties.ops().loginCodeTtlMinutes()
                        + " daqiqa"
                        + addrLine,
                rows);
    }

    private void render(TelegramCallbackReceivedEvent event, View view) {
        notificationPort.editChatMessage(
                event.chatId(), event.messageId(), view.text(), view.buttons());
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
            case "B" -> "🚫 BAN";
            case "U" -> "🔓 UNBAN";
            case "M1" -> "🔇 MUTE (1 soat)";
            case "M24" -> "🔇 MUTE (24 soat)";
            case "M168" -> "🔇 MUTE (7 kun)";
            case "UM" -> "🔊 UNMUTE";
            case "K" -> "👢 KICK";
            default -> code;
        };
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
        SET_ALERT_CHAT
    }
}
