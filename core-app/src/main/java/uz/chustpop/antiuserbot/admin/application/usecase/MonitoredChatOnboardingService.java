package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccess;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccessUnavailableException;
import uz.chustpop.antiuserbot.admin.domain.ClientRoleType;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort.RegisterPendingChatCommand;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter;

/**
 * Self-service group/channel onboarding with strict OWNER approval gate and anti-spam protection.
 *
 * <p>Anyone may add the bot to a group or channel, which creates a {@code PENDING_APPROVAL} record
 * (zero messages/members are tracked until OWNER approves). Rejected chats carry a 24-hour cooldown
 * and are left immediately if re-added; per-actor (3/hr) and global (30/hr) rate limits prevent
 * approval-queue flooding.
 */
@Service
public class MonitoredChatOnboardingService {

    static final char APPROVE_ACTION = 'A';
    private static final long ANONYMOUS_ADMIN_ID = 1_087_968_824L;
    private static final Duration REJECT_COOLDOWN = Duration.ofHours(24);

    private static final Logger log = LoggerFactory.getLogger(MonitoredChatOnboardingService.class);

    private final MonitoredChatPort monitoredChatPort;
    private final ManageClientRolesService clientRolesService;
    private final MonitoredGroupControlService groupControl;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final DetectionSettingsProvider settingsProvider;
    private final GroupAccessPort groupAccessPort;
    private final AdminNotificationPort notificationPort;
    private final CallbackTokenService callbackTokens;
    private final RecordAdminActionUseCase auditUseCase;
    private final AntiUserbotProperties properties;
    private final Clock clock;
    private final SlidingWindowRateLimiter perActorLimiter;
    private final SlidingWindowRateLimiter globalLimiter;

    public MonitoredChatOnboardingService(
            MonitoredChatPort monitoredChatPort,
            ManageClientRolesService clientRolesService,
            MonitoredGroupControlService groupControl,
            MonitoredGroupProvider monitoredGroupProvider,
            DetectionSettingsProvider settingsProvider,
            GroupAccessPort groupAccessPort,
            AdminNotificationPort notificationPort,
            CallbackTokenService callbackTokens,
            RecordAdminActionUseCase auditUseCase,
            AntiUserbotProperties properties,
            Clock clock) {
        this.monitoredChatPort = monitoredChatPort;
        this.clientRolesService = clientRolesService;
        this.groupControl = groupControl;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.settingsProvider = settingsProvider;
        this.groupAccessPort = groupAccessPort;
        this.notificationPort = notificationPort;
        this.callbackTokens = callbackTokens;
        this.auditUseCase = auditUseCase;
        this.properties = properties;
        this.clock = clock;
        this.perActorLimiter = new SlidingWindowRateLimiter(3, Duration.ofHours(1), clock);
        this.globalLimiter = new SlidingWindowRateLimiter(30, Duration.ofHours(1), clock);
    }

    /** Handles a non-owner adding the bot to a group, supergroup, or channel. */
    public void handleExternalBotAdded(BotMembershipUpdatedEvent event) {
        if (event == null || event.chatId() >= 0L) {
            return;
        }
        boolean isSupportedChat =
                "group".equalsIgnoreCase(event.chatType())
                        || "supergroup".equalsIgnoreCase(event.chatType())
                        || "channel".equalsIgnoreCase(event.chatType());
        if (!isSupportedChat) {
            return;
        }
        boolean isIn =
                !"left".equalsIgnoreCase(event.newStatus())
                        && !"kicked".equalsIgnoreCase(event.newStatus());
        if (!isIn) {
            return;
        }
        if (event.chatId() == properties.telegram().adminChatId()
                || monitoredGroupProvider.isMonitored(event.chatId())) {
            return;
        }
        Long actorId = event.actorTelegramUserId();
        if (actorId != null
                && (actorId == ANONYMOUS_ADMIN_ID
                        || settingsProvider.configuredAdminTelegramIds().contains(actorId))) {
            return;
        }

        Instant now = clock.instant();
        Optional<MonitoredChat> existingOpt =
                monitoredChatPort.findByTelegramChatId(event.chatId());
        if (existingOpt.isPresent()) {
            MonitoredChat existing = existingOpt.get();
            if (existing.status() == MonitoredChatStatus.REJECTED
                    && existing.rejectedUntil() != null
                    && existing.rejectedUntil().isAfter(now)) {
                log.info(
                        "Leaving chatId={} immediately: rejected cooldown active until {}",
                        event.chatId(),
                        existing.rejectedUntil());
                groupControl.leaveForeignGroup(event.chatId());
                return;
            }
            if (existing.status() == MonitoredChatStatus.ACTIVE) {
                return;
            }
            if (existing.status() == MonitoredChatStatus.WAITING_ADMIN) {
                handleWaitingAdminPromotion(existing, event);
                return;
            }
            if (existing.status() == MonitoredChatStatus.PENDING_APPROVAL) {
                refreshPendingApprovalMetadata(existing, event);
                return;
            }
        }

        String actorKey = actorId != null ? String.valueOf(actorId) : "anon:" + event.chatId();
        if (!perActorLimiter.tryAcquire(actorKey) || !globalLimiter.tryAcquire("*")) {
            log.warn(
                    "Rate limit exceeded for self-service onboarding actor={} chatId={}; leaving",
                    actorKey,
                    event.chatId());
            groupControl.leaveForeignGroup(event.chatId());
            return;
        }

        boolean botIsAdmin =
                "administrator".equalsIgnoreCase(event.newStatus())
                        || "creator".equalsIgnoreCase(event.newStatus());
        boolean botCanBan = false;
        String resolvedTitle =
                event.chatTitle() != null && !event.chatTitle().isBlank()
                        ? event.chatTitle()
                        : String.valueOf(event.chatId());
        try {
            Optional<GroupAccess> access = groupAccessPort.find(String.valueOf(event.chatId()));
            if (access.isPresent()) {
                botIsAdmin = access.get().admin();
                botCanBan = access.get().canBanMembers();
                if (access.get().title() != null && !access.get().title().isBlank()) {
                    resolvedTitle = access.get().title();
                }
            }
        } catch (GroupAccessUnavailableException ignored) {
            // Keep status observed in my_chat_member.
        }

        MonitoredChat pending =
                monitoredChatPort.registerPendingApproval(
                        new RegisterPendingChatCommand(
                                event.chatId(),
                                event.chatType(),
                                resolvedTitle,
                                event.chatUsername(),
                                actorId,
                                event.actorUsername(),
                                event.actorDisplayName(),
                                botIsAdmin,
                                botCanBan));

        sendOwnerApprovalCard(pending);
        notifyRequesterBestEffort(pending);
    }

    /** Handles OWNER approval/rejection inline callbacks ({@code A}). */
    public void handleApprovalCallback(TelegramCallbackReceivedEvent event, String payload) {
        if (!settingsProvider.configuredOwnerTelegramIds().contains(event.fromTelegramUserId())) {
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Ruxsat yo'q: tasdiqlash faqat OWNER uchun", true);
            return;
        }
        String[] parts = payload.split(":", 2);
        if (parts.length != 2) {
            notificationPort.answerCallback(event.callbackQueryId(), "Noto'g'ri buyruq", true);
            return;
        }
        String mode = parts[0];
        String idPrefix = parts[1].toLowerCase(java.util.Locale.ROOT);
        Optional<MonitoredChat> found =
                monitoredChatPort.listAll().stream()
                        .filter(c -> c.id().toString().startsWith(idPrefix))
                        .findFirst();
        if (found.isEmpty()) {
            notificationPort.answerCallback(event.callbackQueryId(), "So'rov topilmadi", true);
            return;
        }
        MonitoredChat chat = found.get();
        String actorName =
                event.fromUsername() != null && !event.fromUsername().isBlank()
                        ? "@" + event.fromUsername()
                        : String.valueOf(event.fromTelegramUserId());

        if ("R".equals(mode)) {
            rejectChat(chat.id(), event.fromTelegramUserId(), actorName, Optional.empty());
            notificationPort.answerCallback(
                    event.callbackQueryId(), "Rad etildi va bot chiqib ketdi", false);
            notificationPort.editChatMessage(
                    event.chatId(),
                    event.messageId(),
                    "❌ So'rov rad etildi va bot chiqib ketdi:\n"
                            + chat.title()
                            + " ("
                            + chat.telegramChatId()
                            + ")",
                    List.of());
            return;
        }

        ClientRoleType grantRole =
                switch (mode) {
                    case "A" -> ClientRoleType.CLIENT_ADMIN;
                    case "V" -> ClientRoleType.CLIENT_VIEWER;
                    default -> null;
                };
        MonitoredChat approved =
                approveChat(
                        chat.id(),
                        event.fromTelegramUserId(),
                        actorName,
                        grantRole,
                        null,
                        Optional.empty());
        String roleText = grantRole != null ? grantRole.name() : "Faqat OWNER";
        notificationPort.answerCallback(
                event.callbackQueryId(), "Tasdiqlandi (" + roleText + ")", false);
        notificationPort.editChatMessage(
                event.chatId(),
                event.messageId(),
                "✅ Kuzatuv tasdiqlandi (ACTIVE)!\n"
                        + "Chat: "
                        + approved.title()
                        + " ("
                        + approved.telegramChatId()
                        + ")\nMijoz roli: "
                        + roleText,
                List.of());
    }

    /** Approves a pending/paused chat and optionally assigns the requester a client role. */
    public MonitoredChat approveChat(
            UUID chatId,
            long ownerTelegramId,
            String ownerDisplayName,
            ClientRoleType requesterRole,
            Long alertChatIdOverride,
            Optional<Long> expectedVersion) {
        MonitoredChat existing =
                monitoredChatPort
                        .findById(chatId)
                        .orElseThrow(
                                () ->
                                        new uz.chustpop.antiuserbot.monitoring.domain
                                                .MonitoredChatNotFoundException(chatId));
        Long alertChatId =
                alertChatIdOverride != null
                        ? alertChatIdOverride
                        : (requesterRole != null && existing.requestedByTelegramId() != null
                                ? existing.requestedByTelegramId()
                                : properties.telegram().adminChatId());
        MonitoredChat approved =
                monitoredChatPort.approve(chatId, ownerTelegramId, alertChatId, expectedVersion);

        if (requesterRole != null && existing.requestedByTelegramId() != null) {
            clientRolesService.assignRole(
                    approved.id(),
                    existing.requestedByTelegramId(),
                    existing.requestedByUsername(),
                    existing.requestedByName(),
                    requesterRole,
                    ownerTelegramId,
                    ownerDisplayName,
                    "OWNER",
                    null);
            notifyRequesterApprovedBestEffort(approved, requesterRole);
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("monitoredChatId", approved.id().toString());
        details.put("telegramChatId", approved.telegramChatId());
        details.put("requesterRole", requesterRole != null ? requesterRole.name() : "OWNER_ONLY");
        auditUseCase.record(
                new AdminAction(
                        ownerTelegramId,
                        ownerDisplayName,
                        "OWNER",
                        "MONITORED_CHAT_APPROVED",
                        existing.requestedByTelegramId(),
                        details));
        return approved;
    }

    /** Rejects a chat, applies 24-hour anti-spam cooldown, and makes the bot leave the chat. */
    public MonitoredChat rejectChat(
            UUID chatId,
            long ownerTelegramId,
            String ownerDisplayName,
            Optional<Long> expectedVersion) {
        Instant rejectedUntil = clock.instant().plus(REJECT_COOLDOWN);
        MonitoredChat rejected =
                monitoredChatPort.reject(chatId, ownerTelegramId, rejectedUntil, expectedVersion);
        groupControl.leaveForeignGroup(rejected.telegramChatId());

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("monitoredChatId", rejected.id().toString());
        details.put("telegramChatId", rejected.telegramChatId());
        details.put("rejectedUntil", rejectedUntil.toString());
        auditUseCase.record(
                new AdminAction(
                        ownerTelegramId,
                        ownerDisplayName,
                        "OWNER",
                        "MONITORED_CHAT_REJECTED",
                        rejected.requestedByTelegramId(),
                        details));
        return rejected;
    }

    /**
     * Checks whether a {@code WAITING_ADMIN} chat exists when a configured admin promotes or adds
     * the bot directly and handles auto-activation cleanly.
     */
    public boolean tryHandleWaitingAdminForAdmin(BotMembershipUpdatedEvent event) {
        return monitoredChatPort
                .findByTelegramChatId(event.chatId())
                .filter(c -> c.status() == MonitoredChatStatus.WAITING_ADMIN)
                .map(existing -> handleWaitingAdminPromotion(existing, event))
                .orElse(false);
    }

    /**
     * Handles {@code my_chat_member} for a chat pre-registered as {@code WAITING_ADMIN}: as soon as
     * anyone promotes the bot to admin with required rights, it automatically transitions to {@code
     * ACTIVE} without asking for approval again.
     */
    public boolean handleWaitingAdminPromotion(
            MonitoredChat existing, BotMembershipUpdatedEvent event) {
        if (existing == null || existing.status() != MonitoredChatStatus.WAITING_ADMIN) {
            return false;
        }
        String chatType =
                event.chatType() != null && !event.chatType().isBlank()
                        ? event.chatType().trim().toUpperCase(java.util.Locale.ROOT)
                        : existing.chatType();
        String newStatus = event.newStatus() != null ? event.newStatus() : "";
        boolean isLeft = "left".equalsIgnoreCase(newStatus) || "kicked".equalsIgnoreCase(newStatus);
        boolean botIsAdmin =
                "administrator".equalsIgnoreCase(newStatus)
                        || "creator".equalsIgnoreCase(newStatus);
        boolean botCanBan = false;
        String resolvedTitle =
                event.chatTitle() != null && !event.chatTitle().isBlank()
                        ? event.chatTitle()
                        : existing.title();
        String resolvedUsername =
                event.chatUsername() != null && !event.chatUsername().isBlank()
                        ? event.chatUsername()
                        : existing.username();
        if (!isLeft) {
            try {
                Optional<GroupAccess> access = groupAccessPort.find(String.valueOf(event.chatId()));
                if (access.isPresent()) {
                    botIsAdmin = access.get().admin();
                    botCanBan = access.get().canBanMembers();
                    if (access.get().title() != null && !access.get().title().isBlank()) {
                        resolvedTitle = access.get().title();
                    }
                    if (access.get().username() != null && !access.get().username().isBlank()) {
                        resolvedUsername = access.get().username();
                    }
                }
            } catch (GroupAccessUnavailableException ignored) {
                // Keep state reported in my_chat_member.
            }
        }

        if (!isLeft
                && MonitoredGroupControlService.isReadyForMonitoring(
                        chatType, botIsAdmin, botCanBan)) {
            Long approverId =
                    existing.approvedByTelegramId() != null
                            ? existing.approvedByTelegramId()
                            : properties.telegram().adminChatId();
            Long alertChatId =
                    existing.alertChatId() != null
                            ? existing.alertChatId()
                            : properties.telegram().adminChatId();
            monitoredChatPort.approve(existing.id(), approverId, alertChatId, Optional.empty());
            monitoredChatPort.updateMetadata(
                    existing.id(),
                    resolvedTitle,
                    resolvedUsername,
                    null,
                    true,
                    botCanBan,
                    Optional.empty());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("monitoredChatId", existing.id().toString());
            details.put("telegramChatId", existing.telegramChatId());
            details.put("chatType", chatType);
            details.put(
                    "promotedByTelegramId",
                    event.actorTelegramUserId() != null ? event.actorTelegramUserId() : 0L);
            auditUseCase.record(
                    new AdminAction(
                            event.actorTelegramUserId(),
                            event.actorUsername() != null ? "@" + event.actorUsername() : "system",
                            "SYSTEM",
                            "MONITORED_CHAT_AUTO_ACTIVATED",
                            null,
                            details));
            String rightsLine = botCanBan ? "✅ Admin (Ban users yoqilgan)" : "✅ Admin (kanal)";
            notificationPort.sendToChat(
                    properties.telegram().adminChatId(),
                    "✅ Kuzatuv avtomatik boshlandi!\n\n"
                            + "Chat: "
                            + resolvedTitle
                            + (resolvedUsername != null ? " (@" + resolvedUsername + ")" : "")
                            + "\nTuri: "
                            + chatType
                            + " | ID: "
                            + existing.telegramChatId()
                            + "\nBot huquqi: "
                            + rightsLine,
                    List.of(
                            List.of(
                                    NoticeButton.callback(
                                            "🛡 Guruhlar ro'yxati",
                                            callbackTokens.signAdminCallback(
                                                    AdminBotMenuService.MENU_GROUP, "view")),
                                    NoticeButton.callback(
                                            "🏠 Bosh menyu",
                                            callbackTokens.signAdminCallback(
                                                    AdminBotMenuService.MENU_HOME, "home")))));
            return true;
        }

        // Still not ready: keep WAITING_ADMIN and update metadata.
        monitoredChatPort.updateMetadata(
                existing.id(),
                resolvedTitle,
                resolvedUsername,
                null,
                !isLeft && botIsAdmin,
                !isLeft && botCanBan,
                Optional.empty());
        String statusText =
                isLeft
                        ? "bot chatdan chiqarildi"
                        : (botIsAdmin
                                ? "Admin, lekin a’zolarni bloklash huquqi yo‘q"
                                : "Oddiy a’zo (admin emas)");
        notificationPort.sendToChat(
                properties.telegram().adminChatId(),
                "ℹ️ Kutilayotgan chat holati yangilandi (admin huquqi kutilmoqda):\n"
                        + resolvedTitle
                        + " ("
                        + existing.telegramChatId()
                        + ")\nHolat: "
                        + statusText);
        return true;
    }

    private void refreshPendingApprovalMetadata(
            MonitoredChat existing, BotMembershipUpdatedEvent event) {
        String newStatus = event.newStatus() != null ? event.newStatus() : "";
        boolean botIsAdmin =
                "administrator".equalsIgnoreCase(newStatus)
                        || "creator".equalsIgnoreCase(newStatus);
        boolean botCanBan = false;
        String resolvedTitle =
                event.chatTitle() != null && !event.chatTitle().isBlank()
                        ? event.chatTitle()
                        : existing.title();
        String resolvedUsername =
                event.chatUsername() != null && !event.chatUsername().isBlank()
                        ? event.chatUsername()
                        : existing.username();
        try {
            Optional<GroupAccess> access = groupAccessPort.find(String.valueOf(event.chatId()));
            if (access.isPresent()) {
                botIsAdmin = access.get().admin();
                botCanBan = access.get().canBanMembers();
                if (access.get().title() != null && !access.get().title().isBlank()) {
                    resolvedTitle = access.get().title();
                }
                if (access.get().username() != null && !access.get().username().isBlank()) {
                    resolvedUsername = access.get().username();
                }
            }
        } catch (GroupAccessUnavailableException ignored) {
            // Keep state observed in my_chat_member.
        }
        boolean rightsChanged =
                existing.botIsAdmin() != botIsAdmin || existing.botCanBan() != botCanBan;
        monitoredChatPort.updateMetadata(
                existing.id(),
                resolvedTitle,
                resolvedUsername,
                null,
                botIsAdmin,
                botCanBan,
                Optional.empty());
        if (rightsChanged) {
            String rightsLine =
                    botIsAdmin
                            ? (botCanBan
                                    ? "✅ Admin (bloklash huquqi bor)"
                                    : "⚠️ Admin, lekin bloklash huquqi yo‘q")
                            : "⚠️ Oddiy a’zo (admin emas)";
            notificationPort.sendToChat(
                    properties.telegram().adminChatId(),
                    "ℹ️ Kutilayotgan so'rov yangilandi: "
                            + resolvedTitle
                            + " ("
                            + existing.telegramChatId()
                            + ")\nBot huquqi: "
                            + rightsLine);
        }
    }

    /** Leaves and unlinks pending chats that remained unapproved for more than 7 days. */
    public int cleanupStalePendingApprovals(Duration maxAge) {
        Instant cutoff = clock.instant().minus(maxAge);
        List<MonitoredChat> stale =
                monitoredChatPort.findStalePendingBefore(cutoff).stream()
                        .filter(c -> c.status() == MonitoredChatStatus.PENDING_APPROVAL)
                        .toList();
        for (MonitoredChat chat : stale) {
            groupControl.leaveForeignGroup(chat.telegramChatId());
            monitoredChatPort.changeStatus(
                    chat.id(), MonitoredChatStatus.UNLINKED, Optional.empty());
        }
        return stale.size();
    }

    private void sendOwnerApprovalCard(MonitoredChat pending) {
        String shortId = pending.id().toString().substring(0, 8);
        String who =
                (pending.requestedByName() != null ? pending.requestedByName() + " " : "")
                        + (pending.requestedByUsername() != null
                                ? "(@" + pending.requestedByUsername() + ") "
                                : "")
                        + (pending.requestedByTelegramId() != null
                                ? "[ID: " + pending.requestedByTelegramId() + "]"
                                : "(noma'lum)");
        String rightsLine =
                pending.botIsAdmin()
                        ? (pending.botCanBan()
                                ? "✅ Admin (bloklash huquqi bor)"
                                : "⚠️ Admin, lekin bloklash huquqi yo‘q")
                        : "⚠️ Oddiy a’zo (admin emas)";
        String text =
                "📥 Yangi ulanish so‘rovi (tasdiqlash kutilmoqda)\n\n"
                        + "Chat: "
                        + pending.title()
                        + (pending.username() != null ? " (@" + pending.username() + ")" : "")
                        + "\nTuri: "
                        + pending.chatType()
                        + " | ID: "
                        + pending.telegramChatId()
                        + "\nQo‘shgan: "
                        + who
                        + "\nBot huquqi: "
                        + rightsLine
                        + "\n\nℹ️ Tasdiqlanmaguncha bu chatdan hech qanday xabar/a’zo saqlanmaydi.";

        List<List<NoticeButton>> buttons =
                List.of(
                        List.of(
                                NoticeButton.callback(
                                        "✅ Tasdiqlash + Boshqaruvchi",
                                        callbackTokens.signAdminCallback(
                                                APPROVE_ACTION, "A:" + shortId))),
                        List.of(
                                NoticeButton.callback(
                                        "👁 Tasdiqlash + Kuzatuvchi",
                                        callbackTokens.signAdminCallback(
                                                APPROVE_ACTION, "V:" + shortId)),
                                NoticeButton.callback(
                                        "🛡 Faqat platforma egasi",
                                        callbackTokens.signAdminCallback(
                                                APPROVE_ACTION, "O:" + shortId))),
                        List.of(
                                NoticeButton.callback(
                                        "❌ Rad etish va chiqish",
                                        callbackTokens.signAdminCallback(
                                                APPROVE_ACTION, "R:" + shortId))));

        notificationPort.sendToChat(properties.telegram().adminChatId(), text, buttons);
    }

    private void notifyRequesterBestEffort(MonitoredChat pending) {
        if (pending.requestedByTelegramId() == null) {
            return;
        }
        try {
            String rightsHint =
                    pending.botCanBan()
                            ? ""
                            : "\n\n⚠️ Eslatma: To‘liq himoya uchun botga guruhda a’zolarni"
                                    + " bloklash huquqini bering.";
            notificationPort.sendToChat(
                    pending.requestedByTelegramId(),
                    "⏳ So'rovingiz qabul qilindi!\n\n"
                            + "Guruh/kanal: "
                            + pending.title()
                            + "\nHolat: Tasdiqlash kutilmoqda."
                            + rightsHint
                            + "\n\nTasdiqlangach sizga xabar beriladi va /start orqali boshqaruv"
                            + " menyusi ochiladi.");
        } catch (RuntimeException ex) {
            log.debug(
                    "Could not DM onboarding requester {}: {}",
                    pending.requestedByTelegramId(),
                    LogSanitizer.describe(ex));
        }
    }

    private void notifyRequesterApprovedBestEffort(MonitoredChat chat, ClientRoleType role) {
        if (chat.requestedByTelegramId() == null) {
            return;
        }
        try {
            notificationPort.sendToChat(
                    chat.requestedByTelegramId(),
                    "✅ Tabriklaymiz! Guruh/kanalingiz himoyaga ulandi!\n\n"
                            + "Chat: "
                            + chat.title()
                            + "\nSizning rolingiz: "
                            + ClientBotMenuService.roleUz(role)
                            + "\n\nBoshqaruv markazini ochish uchun /start yuboring.");
        } catch (RuntimeException ex) {
            log.debug(
                    "Could not DM approved requester {}: {}",
                    chat.requestedByTelegramId(),
                    LogSanitizer.describe(ex));
        }
    }
}
