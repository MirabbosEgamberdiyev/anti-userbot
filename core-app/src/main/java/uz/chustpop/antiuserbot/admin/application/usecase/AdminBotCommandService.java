package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.AuthRelayResult;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.WorkerControlStatus;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberSummary;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.AdminCallback;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;
import uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter;

/** Handles all authorized Telegram admin bot commands, group-link prompts, and admin callbacks. */
@Service
public class AdminBotCommandService {

    private static final Logger log = LoggerFactory.getLogger(AdminBotCommandService.class);
    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");

    /** A "link this group" button is valid for this long after the prompt was sent. */
    static final Duration LINK_PROMPT_TTL = Duration.ofHours(24);

    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(TASHKENT_ZONE);

    private final AdminNotificationPort notificationPort;
    private final ManageExternalSourcesUseCase externalSourcesUseCase;
    private final MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase;
    private final DetectionQueryPort detectionQueryPort;
    private final ManageWhitelistUseCase whitelistUseCase;
    private final MemberQueryPort memberQueryPort;
    private final LinkMonitoredGroupUseCase linkMonitoredGroupUseCase;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final DetectionSettingsProvider settingsProvider;
    private final TelegramPublicChatLookupPort publicChatLookupPort;
    private final WorkerControlPort workerControlPort;
    private final AdminAuthService authService;
    private final CallbackTokenService callbackTokens;
    private final AntiUserbotProperties properties;
    private final UpdateDeduplicationPort updateDeduplicationPort;
    private final RecordAdminActionUseCase auditUseCase;

    private static final Set<String> AUDITED_COMMANDS =
            Set.of(
                    "/add_source",
                    "/pause_source",
                    "/resume_source",
                    "/web_login",
                    "/tdlib_code",
                    "/tdlib_password");
    private final Clock clock;
    // Replies to unauthorized users are throttled so strangers cannot flood the outbox (which is
    // globally rate limited) and delay real alerts.
    private final SlidingWindowRateLimiter rejectionPerActor;
    private final SlidingWindowRateLimiter rejectionGlobal;

    public AdminBotCommandService(
            AdminNotificationPort notificationPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase,
            DetectionQueryPort detectionQueryPort,
            ManageWhitelistUseCase whitelistUseCase,
            MemberQueryPort memberQueryPort,
            LinkMonitoredGroupUseCase linkMonitoredGroupUseCase,
            MonitoredGroupProvider monitoredGroupProvider,
            DetectionSettingsProvider settingsProvider,
            TelegramPublicChatLookupPort publicChatLookupPort,
            WorkerControlPort workerControlPort,
            AdminAuthService authService,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            UpdateDeduplicationPort updateDeduplicationPort,
            RecordAdminActionUseCase auditUseCase,
            Clock clock) {
        this.notificationPort = notificationPort;
        this.externalSourcesUseCase = externalSourcesUseCase;
        this.workerHeartbeatUseCase = workerHeartbeatUseCase;
        this.detectionQueryPort = detectionQueryPort;
        this.whitelistUseCase = whitelistUseCase;
        this.memberQueryPort = memberQueryPort;
        this.linkMonitoredGroupUseCase = linkMonitoredGroupUseCase;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.settingsProvider = settingsProvider;
        this.publicChatLookupPort = publicChatLookupPort;
        this.workerControlPort = workerControlPort;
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
     * so a failing command can still report the error to the admin (a rolled-back outer transaction
     * would also discard the error reply).
     */
    public void handleCommand(AdminChatCommandEvent event) {
        if (event == null || event.text() == null) {
            return;
        }
        boolean inAdminChat = Objects.equals(event.chatId(), properties.telegram().adminChatId());
        boolean configuredAdmin =
                settingsProvider.configuredAdminTelegramIds().contains(event.actorTelegramUserId());
        String trimmed = event.text().trim();
        String[] parts = trimmed.split("\\s+", 4);
        String command = normalizeCommand(parts[0]);
        if (!inAdminChat || !configuredAdmin) {
            rejectCommand(event, command, configuredAdmin);
            return;
        }
        try {
            dispatchCommand(command, parts, event);
            auditCommand(command, parts, event, "OK");
        } catch (RuntimeException ex) {
            auditCommand(command, parts, event, "FAILED");
            log.warn("Admin command {} failed: {}", command, LogSanitizer.describe(ex));
            notificationPort.sendToAdminChat(
                    "Buyruq bajarilmadi ("
                            + command
                            + "): ichki xato. Qayta urinib ko'ring yoki loglarni tekshiring.");
        }
    }

    /**
     * State-changing commands go to the append-only audit log. Arguments are recorded only where
     * they are public identifiers (a source chat id or @username, the requested role); login codes,
     * TDLib OTP codes and 2FA passwords are never written anywhere.
     */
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
        try {
            auditUseCase.record(
                    new AdminAction(
                            event.actorTelegramUserId(),
                            event.actorUsername(),
                            "ADMIN",
                            "BOT_COMMAND",
                            null,
                            details));
        } catch (RuntimeException ex) {
            log.error(
                    "Could not write audit entry for admin command {}: {}",
                    command,
                    LogSanitizer.describe(ex));
        }
    }

    private void rejectCommand(AdminChatCommandEvent event, String command, boolean admin) {
        log.warn(
                "Rejected admin command {} from telegramUserId={} in chatId={} (configuredAdmin={})",
                command,
                event.actorTelegramUserId(),
                event.chatId(),
                admin);
        // Commands typed in a private chat with the bot are only acted on in the admin chat; a
        // stranger gets one short notice per 30 minutes, never any data.
        if (!rejectionPerActor.tryAcquire(String.valueOf(event.actorTelegramUserId()))
                || !rejectionGlobal.tryAcquire("*")) {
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

    private void dispatchCommand(String command, String[] parts, AdminChatCommandEvent event) {
        switch (command) {
            case "/start", "/status" -> sendStatusReport(event.actorTelegramUserId());
            case "/help" -> sendHelp();
            case "/sources" -> listSources();
            case "/add_source" -> addSource(parts);
            case "/pause_source" -> updateSourceStatus(parts, "PAUSED");
            case "/resume_source" -> updateSourceStatus(parts, "ACTIVE");
            case "/whitelist_add" -> addWhitelist(parts, event);
            case "/whitelist_remove" -> removeWhitelist(parts, event);
            case "/suspects" -> listSuspects();
            case "/stats" -> sendStats();
            case "/digest" -> sendDigest();
            case "/tdlib_status" -> sendTdlibStatus();
            case "/tdlib_code" -> submitTdlibCode(parts, event);
            case "/tdlib_password" -> submitTdlibPassword(parts, event);
            case "/web_login" -> issueWebLoginCode(parts, event.actorTelegramUserId());
            default ->
                    notificationPort.sendToAdminChat(
                            "Noma'lum buyruq: " + command + "\nYordam uchun: /help");
        }
    }

    public void handleBotMembershipUpdate(BotMembershipUpdatedEvent event) {
        if (event == null || event.chatId() == 0L) {
            return;
        }
        boolean isGroup =
                "group".equalsIgnoreCase(event.chatType())
                        || "supergroup".equalsIgnoreCase(event.chatType());
        if (!isGroup) {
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
        if (nowPlainMember) {
            if (monitored) {
                notificationPort.sendWarningToAdminChat(
                        "OGOHLANTIRISH: Bot kuzatilayotgan guruhda ("
                                + title
                                + ") admin emas"
                                + (wasAdmin ? " (admin huquqi olib tashlandi)" : "")
                                + ". A'zolar kirib-chiqishi (chat_member) kelmaydi va BAN/UNBAN"
                                + " ishlamaydi. Botni \"Ban users\" huquqi bilan Admin qiling.");
            } else if (addedByAdmin) {
                notificationPort.sendToAdminChat(
                        "Bot guruhga oddiy a'zo sifatida qo'shildi: "
                                + title
                                + " (chat ID "
                                + event.chatId()
                                + "). Kuzatuvni boshlash uchun botni \"Ban users\" huquqi bilan"
                                + " Admin qiling — shundan so'ng ulash tugmasi chiqadi.");
            }
            return;
        }
        if (nowAdmin) {
            if (monitored) {
                return;
            }
            if (!addedByAdmin) {
                // Anyone can add a bot to their own group; only prompts caused by a configured
                // admin reach the admin chat, so strangers cannot spam it.
                log.info(
                        "Ignoring bot promotion in chatId={} by non-admin telegramUserId={}",
                        event.chatId(),
                        event.actorTelegramUserId());
                return;
            }
            String payload =
                    event.chatId() + ":" + Long.toString(clock.instant().getEpochSecond(), 36);
            String linkToken = callbackTokens.signAdminCallback('L', payload);
            String cancelToken = callbackTokens.signAdminCallback('X', payload);
            String text =
                    "Bot yangi guruhga Admin qilib qo'shildi:\n"
                            + "Nomi: "
                            + title
                            + "\nChat ID: "
                            + event.chatId()
                            + "\n\nUshbu guruhni asosiy kuzatiladigan guruh sifatida ulaymizmi?";
            notificationPort.sendToChat(
                    properties.telegram().adminChatId(),
                    text,
                    List.of(
                            List.of(
                                    NoticeButton.callback("Ushbu guruhni ulash", linkToken),
                                    NoticeButton.callback("Bekor qilish", cancelToken))));
        } else if (("left".equalsIgnoreCase(status) || "kicked".equalsIgnoreCase(status))
                && monitoredGroupProvider.isMonitored(event.chatId())) {
            notificationPort.sendWarningToAdminChat(
                    "OGOHLANTIRISH: Bot kuzatilayotgan guruhdan chiqarildi ("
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
        if (event.chatId() != properties.telegram().adminChatId()
                || !settingsProvider
                        .configuredAdminTelegramIds()
                        .contains(event.fromTelegramUserId())) {
            notificationPort.answerCallback(event.callbackQueryId(), "Ruxsat yo'q", true);
            return;
        }
        AdminCallback cb = verifiedOpt.get();
        if (cb.action() == 'X') {
            notificationPort.answerCallback(event.callbackQueryId(), "Bekor qilindi", false);
            notificationPort.sendToAdminChat("Guruh ulash bekor qilindi.");
            return;
        }
        if (cb.action() == 'L') {
            Optional<Long> targetOpt = parseLinkPayload(cb.payload());
            if (targetOpt.isEmpty()) {
                notificationPort.answerCallback(
                        event.callbackQueryId(),
                        "Bu tugma muddati tugagan. Botni guruhda qayta Admin qiling.",
                        true);
                return;
            }
            try {
                long targetChatId = targetOpt.get();
                LinkedGroup linked = linkMonitoredGroupUseCase.linkGroup(targetChatId, null);
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Guruh ulandi: " + linked.chatId(), false);
                notificationPort.sendToAdminChat(
                        "Kuzatiladigan guruh muvaffaqiyatli ulandi:\nChat ID: "
                                + linked.chatId()
                                + " ("
                                + linked.source()
                                + ")\nEndi guruhdagi xabarlar va BAN/UNBAN to'liq ishlaydi.");
            } catch (RuntimeException ex) {
                log.warn("Linking monitored group failed: {}", LogSanitizer.describe(ex));
                notificationPort.answerCallback(
                        event.callbackQueryId(), "Guruhni ulab bo'lmadi", true);
            }
        }
    }

    /** Payload {@code <chatId>:<issued epoch seconds, base 36>}; empty when malformed/expired. */
    private Optional<Long> parseLinkPayload(String payload) {
        int sep = payload.lastIndexOf(':');
        if (sep <= 0) {
            return Optional.empty();
        }
        try {
            long chatId = Long.parseLong(payload.substring(0, sep));
            long issuedAt = Long.parseLong(payload.substring(sep + 1), 36);
            Instant issued = Instant.ofEpochSecond(issuedAt);
            Instant now = clock.instant();
            if (issued.isAfter(now.plus(Duration.ofMinutes(5)))
                    || now.isAfter(issued.plus(LINK_PROMPT_TTL))) {
                return Optional.empty();
            }
            return Optional.of(chatId);
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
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
                                        + "Botni guruhingizga Admin qilib qo'shing, shunda ulash tugmasi chiqadi.");

        String workerLine = formatWorkerLine();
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
                /status — tizim, guruh va TDLib worker holati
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
                /web_login [owner] — Web Admin UI (/admin) uchun bir martalik kod (standart rol ADMIN)""";
        notificationPort.sendToAdminChat(text);
    }

    private void listSources() {
        List<ExternalSourceView> all = externalSourcesUseCase.listAll();
        if (all.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Tashqi manbalar ro'yxati bo'sh.\nQo'shish: /add_source <@username|chatId> <nomi>");
            return;
        }
        StringBuilder sb =
                new StringBuilder("Tashqi kuzatiladigan manbalar (" + all.size() + "):\n");
        for (ExternalSourceView src : all) {
            String shortId = src.id().toString().substring(0, 8);
            sb.append("- [")
                    .append(src.status())
                    .append("] ")
                    .append(src.title())
                    .append(src.username() != null ? " (@" + src.username() + ")" : "")
                    .append(" | chatId=")
                    .append(src.telegramChatId())
                    .append(" | id=")
                    .append(shortId)
                    .append('\n');
        }
        notificationPort.sendToAdminChat(sb.toString().trim());
    }

    private void addSource(String[] parts) {
        if (parts.length < 2) {
            notificationPort.sendToAdminChat(
                    "Format: /add_source <@username|chatId> [nomi]\nMasalan: /add_source @chust_taxi Chust Taksi");
            return;
        }
        String target = parts[1].trim();
        String explicitTitle =
                parts.length >= 3
                        ? (parts.length == 4 ? parts[2] + " " + parts[3] : parts[2]).trim()
                        : null;

        Long chatId = tryParseLong(target);
        if (chatId != null && chatId >= 0) {
            notificationPort.sendToAdminChat(
                    "Guruh/kanal chatId manfiy son bo'ladi (masalan -1001234567890). Foydalanuvchi"
                            + " ID manba bo'la olmaydi.");
            return;
        }
        if (chatId != null) {
            String title =
                    explicitTitle != null && !explicitTitle.isBlank()
                            ? explicitTitle
                            : "Manba " + chatId;
            String sourceType = String.valueOf(chatId).startsWith("-100") ? "CHANNEL" : "GROUP";
            ExternalSourceView saved =
                    externalSourcesUseCase.registerOrReactivate(
                            new RegisterExternalSourceCommand(
                                    chatId, null, title, sourceType, null));
            notificationPort.sendToAdminChat(
                    "Tashqi manba qo'shildi: "
                            + saved.title()
                            + " (chatId="
                            + saved.telegramChatId()
                            + ", id="
                            + saved.id().toString().substring(0, 8)
                            + ")");
            return;
        }

        Optional<PublicChatInfo> lookedUp = publicChatLookupPort.lookupPublicChat(target);
        if (lookedUp.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Ommaviy manba topilmadi ("
                            + target
                            + "). Agar yopiq guruh/kanal bo'lsa, raqamli chatId bilan kiriting: /add_source -1001234567890 Nomi");
            return;
        }
        PublicChatInfo info = lookedUp.get();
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
                "Tashqi manba qo'shildi: "
                        + saved.title()
                        + (saved.username() != null ? " (@" + saved.username() + ")" : "")
                        + " | chatId="
                        + saved.telegramChatId()
                        + " | id="
                        + saved.id().toString().substring(0, 8));
    }

    private void updateSourceStatus(String[] parts, String newStatus) {
        if (parts.length < 2) {
            notificationPort.sendToAdminChat("Format: " + parts[0] + " <id|chatId|@username>");
            return;
        }
        String key = parts[1].trim();
        Optional<ExternalSourceView> match = findSourceByKey(key);
        if (match.isEmpty()) {
            notificationPort.sendToAdminChat("Manba topilmadi: " + key);
            return;
        }
        ExternalSourceView updated =
                externalSourcesUseCase.updateStatus(
                        match.get().id(), newStatus, Optional.of(match.get().version()));
        notificationPort.sendToAdminChat(
                "Manba holati yangilandi: " + updated.title() + " -> " + updated.status());
    }

    private Optional<ExternalSourceView> findSourceByKey(String key) {
        List<ExternalSourceView> all = externalSourcesUseCase.listAll();
        try {
            UUID fullId = UUID.fromString(key);
            return all.stream().filter(s -> s.id().equals(fullId)).findFirst();
        } catch (IllegalArgumentException ignored) {
            // Try chatId, prefix, or @username below
        }
        Long chatId = tryParseLong(key);
        if (chatId != null) {
            return all.stream().filter(s -> s.telegramChatId() == chatId).findFirst();
        }
        String cleanUser = key.startsWith("@") ? key.substring(1) : key;
        return all.stream()
                .filter(
                        s ->
                                s.id().toString().startsWith(key.toLowerCase(Locale.ROOT))
                                        || (s.username() != null
                                                && s.username().equalsIgnoreCase(cleanUser)))
                .findFirst();
    }

    private void addWhitelist(String[] parts, AdminChatCommandEvent event) {
        if (parts.length < 2) {
            notificationPort.sendToAdminChat("Format: /whitelist_add <userId|@username> [sabab]");
            return;
        }
        Optional<Long> targetUserId = resolveUserId(parts[1]);
        if (targetUserId.isEmpty()) {
            notificationPort.sendToAdminChat(
                    "Foydalanuvchi bazada topilmadi: "
                            + parts[1]
                            + ". Raqamli Telegram ID kiriting.");
            return;
        }
        String reason =
                parts.length >= 3
                        ? (parts.length == 4 ? parts[2] + " " + parts[3] : parts[2])
                        : "Admin buyrug'i";
        String actor =
                event.actorUsername() != null
                        ? "@" + event.actorUsername()
                        : String.valueOf(event.actorTelegramUserId());
        boolean added =
                whitelistUseCase.addToWhitelist(
                        targetUserId.get(), event.actorTelegramUserId(), actor, reason);
        notificationPort.sendToAdminChat(
                added
                        ? "Oq ro'yxatga qo'shildi: ID " + targetUserId.get()
                        : "A'zo bazada topilmadi: ID " + targetUserId.get());
    }

    private void removeWhitelist(String[] parts, AdminChatCommandEvent event) {
        if (parts.length < 2) {
            notificationPort.sendToAdminChat("Format: /whitelist_remove <userId|@username>");
            return;
        }
        Optional<Long> targetUserId = resolveUserId(parts[1]);
        if (targetUserId.isEmpty()) {
            notificationPort.sendToAdminChat("Foydalanuvchi topilmadi: " + parts[1]);
            return;
        }
        String actor =
                event.actorUsername() != null
                        ? "@" + event.actorUsername()
                        : String.valueOf(event.actorTelegramUserId());
        boolean removed =
                whitelistUseCase.removeFromWhitelist(
                        targetUserId.get(), event.actorTelegramUserId(), actor);
        notificationPort.sendToAdminChat(
                removed
                        ? "Oq ro'yxatdan chiqarildi: ID " + targetUserId.get()
                        : "Faol oq ro'yxat yozuvi topilmadi: ID " + targetUserId.get());
    }

    private void listSuspects() {
        SuspiciousMemberPage page = detectionQueryPort.listSuspiciousMembers(null, null, 15);
        if (page.items().isEmpty()) {
            notificationPort.sendToAdminChat("Hozircha shubhali profillar qayd etilmagan.");
            return;
        }
        StringBuilder sb =
                new StringBuilder("Oxirgi shubhali profillar (" + page.items().size() + "):\n");
        for (SuspiciousMemberSummary m : page.items()) {
            sb.append("- [")
                    .append(m.riskLevel())
                    .append(" ")
                    .append(m.riskScore())
                    .append("] ID=")
                    .append(m.telegramUserId())
                    .append(m.currentUsername() != null ? " @" + m.currentUsername() : "")
                    .append(" | ")
                    .append(m.membershipStatus())
                    .append(" | ")
                    .append(SHORT_DT.format(m.assessedAt()))
                    .append('\n');
        }
        notificationPort.sendToAdminChat(sb.toString().trim());
    }

    private void sendStats() {
        Instant now = clock.instant();
        DetectionStats stats = detectionQueryPort.getStats(now.minus(Duration.ofDays(7)), now);
        OutboxSnapshot outbox = notificationPort.outboxSnapshot();
        int activeSources = externalSourcesUseCase.listActive().size();
        notificationPort.sendToAdminChat(
                String.format(
                        Locale.ROOT,
                        "7 kunlik statistika:\n"
                                + "- Jami alertlar: %d (HIGH: %d, CRITICAL: %d)\n"
                                + "- BAN: %d | Xato (FP): %d (FP ulushi: %.1f%%)\n"
                                + "- Faol tashqi manbalar: %d\n"
                                + "- Outbox: %d pending, %d processing, %d failed (24s)",
                        stats.alertsTotal(),
                        stats.highAlerts(),
                        stats.criticalAlerts(),
                        stats.bansCount(),
                        stats.falsePositivesCount(),
                        stats.falsePositiveRate() * 100.0,
                        activeSources,
                        outbox.pending(),
                        outbox.processing(),
                        outbox.failedLast24h()));
    }

    private void sendDigest() {
        Optional<String> digestOpt = notificationPort.digestText();
        notificationPort.sendToAdminChat(
                digestOpt.orElse("Oxirgi 24 soatda MEDIUM xavfli yangi holatlar yo'q."));
    }

    private void sendTdlibStatus() {
        notificationPort.sendToAdminChat(formatWorkerLine());
    }

    private void submitTdlibCode(String[] parts, AdminChatCommandEvent event) {
        if (event.messageId() != null) {
            notificationPort.deleteMessage(event.chatId(), event.messageId());
        }
        if (parts.length < 2) {
            notificationPort.sendToAdminChat("Format: /tdlib_code <12345>");
            return;
        }
        AuthRelayResult res = workerControlPort.submitCode(parts[1]);
        notificationPort.sendToAdminChat(
                (res.accepted() ? "TDLib OTP: " : "TDLib OTP rad etildi: ") + res.message());
    }

    private void submitTdlibPassword(String[] parts, AdminChatCommandEvent event) {
        if (event.messageId() != null) {
            notificationPort.deleteMessage(event.chatId(), event.messageId());
        }
        if (parts.length < 2) {
            notificationPort.sendToAdminChat("Format: /tdlib_password <2fa-parol>");
            return;
        }
        String rawPwd = event.text().trim().substring(parts[0].length()).trim();
        AuthRelayResult res = workerControlPort.submitPassword(rawPwd);
        notificationPort.sendToAdminChat(
                (res.accepted() ? "TDLib 2FA: " : "TDLib 2FA rad etildi: ") + res.message());
    }

    private void issueWebLoginCode(String[] parts, long actorId) {
        // Least privilege: ADMIN unless OWNER (audit log access) is asked for explicitly.
        String requestedRole =
                parts.length >= 2 && "OWNER".equalsIgnoreCase(parts[1]) ? "OWNER" : "ADMIN";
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
        } catch (RuntimeException ex) {
            log.warn("Web login code issue failed: {}", LogSanitizer.describe(ex));
            notificationPort.sendToAdminChat(
                    "Web login kodi yaratilmadi: JWT_HMAC_SECRET_BASE64 sozlanganini tekshiring.");
        }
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

    private Optional<Long> resolveUserId(String arg) {
        Long numeric = tryParseLong(arg);
        if (numeric != null) {
            return Optional.of(numeric);
        }
        return memberQueryPort.findByUsername(arg).map(MemberSnapshot::telegramUserId);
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

    private static String normalizeCommand(String token) {
        String cmd = token.trim();
        int atIdx = cmd.indexOf('@');
        if (atIdx >= 0) {
            cmd = cmd.substring(0, atIdx);
        }
        return cmd.toLowerCase(Locale.ROOT);
    }
}
