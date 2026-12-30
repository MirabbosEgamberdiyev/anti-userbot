package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccess;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccessUnavailableException;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort.RegisterWaitingAdminCommand;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMigratedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;

/**
 * Manages pre-registration ({@code WAITING_ADMIN}), activation ({@code ACTIVE}), unlink, and status
 * checks for multi-tenant monitored groups and channels. Admins can register a chat anytime — even
 * before the bot is added or promoted — and monitoring begins automatically once admin rights are
 * granted.
 */
@Service
public class MonitoredGroupControlService {

    static final char LINK = 'L';
    static final char UNLINK = 'U';
    static final char CANCEL = 'X';

    /** A button of a question is valid for this long after the question was sent. */
    static final Duration PROMPT_TTL = Duration.ofHours(24);

    private static final Logger log = LoggerFactory.getLogger(MonitoredGroupControlService.class);
    private static final String NO_ANSWER = "Telegram javob bermadi, birozdan keyin qayta urining.";
    private static final String DEFAULT_BOT_USERNAME = "PosbonOnlineBot";

    private final AdminNotificationPort notificationPort;
    private final LinkMonitoredGroupUseCase linkUseCase;
    private final MonitoredGroupProvider groupProvider;
    private final MonitoredChatPort monitoredChatPort;
    private final ManageExternalSourcesUseCase externalSources;
    private final GroupAccessPort groupAccess;
    private final TelegramPublicChatLookupPort publicChatLookupPort;
    private final CallbackTokenService callbackTokens;
    private final RecordAdminActionUseCase auditUseCase;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public MonitoredGroupControlService(
            AdminNotificationPort notificationPort,
            LinkMonitoredGroupUseCase linkUseCase,
            MonitoredGroupProvider groupProvider,
            MonitoredChatPort monitoredChatPort,
            ManageExternalSourcesUseCase externalSources,
            GroupAccessPort groupAccess,
            TelegramPublicChatLookupPort publicChatLookupPort,
            CallbackTokenService callbackTokens,
            RecordAdminActionUseCase auditUseCase,
            AntiUserbotProperties properties,
            Clock clock) {
        this.notificationPort = notificationPort;
        this.linkUseCase = linkUseCase;
        this.groupProvider = groupProvider;
        this.monitoredChatPort = monitoredChatPort;
        this.externalSources = externalSources;
        this.groupAccess = groupAccess;
        this.publicChatLookupPort = publicChatLookupPort;
        this.callbackTokens = callbackTokens;
        this.auditUseCase = auditUseCase;
        this.properties = properties;
        this.clock = clock;
    }

    /** {@code /group} */
    public void showGroup() {
        notificationPort.sendToAdminChat(formatGroupDetails(true));
    }

    /** Formats monitored groups/channels summary for the interactive menu or {@code /group}. */
    public String formatGroupDetails(boolean includeSlashHints) {
        if (monitoredChatPort != null) {
            List<MonitoredChat> active = monitoredChatPort.listByStatus(MonitoredChatStatus.ACTIVE);
            List<MonitoredChat> waiting =
                    monitoredChatPort.listByStatus(MonitoredChatStatus.WAITING_ADMIN);
            if (!active.isEmpty() || !waiting.isEmpty()) {
                StringBuilder sb = new StringBuilder("🛡 Kuzatilayotgan guruh va kanallar\n");
                sb.append("Faol: ")
                        .append(active.size())
                        .append(" ta · Admin kutilmoqda: ")
                        .append(waiting.size())
                        .append(" ta\n");
                if (!active.isEmpty()) {
                    sb.append("\n✅ Faol kuzatuv:\n");
                    for (MonitoredChat c : active.stream().limit(8).toList()) {
                        sb.append("• ")
                                .append(c.title())
                                .append(" [")
                                .append(chatTypeUz(c.chatType()))
                                .append("] — ID: ")
                                .append(c.telegramChatId())
                                .append(" · ")
                                .append(formatStoredRights(c))
                                .append('\n');
                    }
                }
                if (!waiting.isEmpty()) {
                    sb.append("\n⏳ Admin huquqi kutilmoqda:\n");
                    for (MonitoredChat c : waiting.stream().limit(8).toList()) {
                        sb.append("• ")
                                .append(c.title())
                                .append(" [")
                                .append(chatTypeUz(c.chatType()))
                                .append("] — ID: ")
                                .append(c.telegramChatId())
                                .append(" · ")
                                .append(formatStoredRights(c))
                                .append('\n');
                    }
                }
                return includeSlashHints
                        ? sb.toString().trim()
                                + "\n\nQo'shish: /set_group <chatId|@username>\nTo'xtatish: /unlink_group"
                        : sb.toString().trim();
            }
        }
        Optional<LinkedGroup> current = groupProvider.linkedGroup();
        if (current.isEmpty()) {
            return includeSlashHints
                    ? "Hech qaysi guruh kuzatilmayapti.\nQo'shish: /set_group <chatId|@username>"
                    : "🛡 Hech qaysi guruh yoki kanal qo'shilmagan\n\n"
                            + "Istalgan guruh yoki kanalni oldindan ham qo'shishingiz mumkin —"
                            + " egasi botni \"Ban users\" huquqi bilan Admin qilishi bilanoq"
                            + " kuzatuv avtomatik boshlanadi.";
        }
        LinkedGroup group = current.get();
        String rights;
        String title = group.title();
        try {
            Optional<GroupAccess> access = groupAccess.find(String.valueOf(group.chatId()));
            rights = access.map(MonitoredGroupControlService::rights).orElse("bot guruhda yo'q");
            title = access.map(GroupAccess::title).orElse(title);
        } catch (GroupAccessUnavailableException ex) {
            rights = "tekshirib bo'lmadi, Telegram javob bermadi";
        }
        String base =
                "Kuzatilayotgan guruh: "
                        + (title != null ? title : "(nomi noma'lum)")
                        + "\nChat ID: "
                        + group.chatId()
                        + "\nBot huquqi: "
                        + rights;
        return includeSlashHints
                ? base
                        + "\n\nYana qo'shish: /set_group <chatId|@username>"
                        + "\nTo'xtatish: /unlink_group"
                : base;
    }

    /** Short one-line summary of the watched chats for the main hub. */
    public String shortRightsSummary() {
        if (monitoredChatPort != null) {
            int active = monitoredChatPort.listByStatus(MonitoredChatStatus.ACTIVE).size();
            int waiting = monitoredChatPort.listByStatus(MonitoredChatStatus.WAITING_ADMIN).size();
            if (active > 0 || waiting > 0) {
                if (active > 0 && waiting > 0) {
                    return active + " ta faol, " + waiting + " ta kutilmoqda";
                }
                if (active > 0) {
                    return active + " ta faol";
                }
                return waiting + " ta (admin kutilmoqda)";
            }
        }
        Optional<LinkedGroup> current = groupProvider.linkedGroup();
        if (current.isEmpty()) {
            return "ULANMAGAN";
        }
        try {
            return groupAccess
                    .find(String.valueOf(current.get().chatId()))
                    .map(MonitoredGroupControlService::rights)
                    .orElse("bot guruhda yo'q");
        } catch (GroupAccessUnavailableException ex) {
            return "tekshirib bo'lmadi";
        }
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

    /** {@code /set_group <chatId|@username>} */
    public void requestGroup(String[] parts) {
        requestGroup(parts, null, null);
    }

    public void requestGroup(String[] parts, Long actorTelegramId, String actorUsername) {
        if (parts.length < 2) {
            notificationPort.sendToAdminChat(
                    "Format: /set_group <chatId|@username>\nMasalan: /set_group -1001234567890");
            return;
        }
        requestGroupTarget(parts[1].trim(), actorTelegramId, actorUsername, null);
    }

    /** Validates and immediately activates (or pre-registers as {@code WAITING_ADMIN}). */
    public boolean requestGroupTarget(String chat) {
        return requestGroupTarget(chat, null, null, null);
    }

    /**
     * Registers or activates a group/channel immediately — even if the bot is not yet in it or not
     * yet promoted to admin. Returns {@code true} if handled/saved, {@code false} if input was
     * invalid so the interactive prompt can remain open for retry.
     */
    public boolean requestGroupTarget(
            String rawTarget, Long actorTelegramId, String actorUsername, String forwardedTitle) {
        return requestGroupTarget(rawTarget, actorTelegramId, actorUsername, forwardedTitle, null);
    }

    public boolean requestGroupTarget(
            String rawTarget,
            Long actorTelegramId,
            String actorUsername,
            String forwardedTitle,
            String forwardedType) {
        String chat = normalizeChatInput(rawTarget);
        if (chat == null || !chat.matches("-\\d{1,18}|@\\w{4,32}")) {
            notificationPort.sendToAdminChat(
                    "Noto'g'ri format. Manfiy Chat ID (masalan: -1001234567890) yoki @username"
                            + " yuboring (yoki xabar forward qiling).",
                    cancelOnlyButtons());
            return false;
        }

        Optional<GroupAccess> accessOpt;
        try {
            accessOpt = groupAccess.find(chat);
        } catch (GroupAccessUnavailableException ex) {
            notificationPort.sendToAdminChat(NO_ANSWER, cancelOnlyButtons());
            return false;
        }

        if (accessOpt.isPresent()) {
            GroupAccess group = accessOpt.get();
            if (!group.isGroupOrChannel()) {
                notificationPort.sendToAdminChat(
                        "Bu guruh yoki kanal emas. Boshqa manzil yuboring.", cancelOnlyButtons());
                return false;
            }
            if (isExternalSourceActive(group.chatId())) {
                notificationPort.sendToAdminChat(
                        "Bu chat hozir tashqi manba sifatida kuzatilyapti. Avval manbani to'xtating"
                                + " yoki boshqa guruh/kanal yuboring.",
                        cancelOnlyButtons());
                return false;
            }
            String chatType = normalizeTelegramType(group.type(), group.chatId());
            String title = group.title() != null && !group.title().isBlank() ? group.title() : chat;
            boolean ready = isReadyForMonitoring(chatType, group.admin(), group.canBanMembers());

            if (ready) {
                activateChat(
                        group.chatId(),
                        chatType,
                        title,
                        group.username(),
                        actorTelegramId,
                        actorUsername,
                        group.admin(),
                        group.canBanMembers());
                return true;
            }
            String stateLabel =
                    group.admin()
                            ? "Admin, lekin \"Ban users\" huquqi yo'q"
                            : "oddiy a'zo (Admin emas)";
            preRegisterWaitingAdmin(
                    group.chatId(),
                    chatType,
                    title,
                    group.username(),
                    actorTelegramId,
                    actorUsername,
                    group.admin(),
                    group.canBanMembers(),
                    stateLabel);
            return true;
        }

        // Bot is not yet in this chat (or cannot see it via getChat). Still allow pre-registration!
        Long numericId = tryParseLong(chat);
        if (numericId != null) {
            if (isExternalSourceActive(numericId)) {
                notificationPort.sendToAdminChat(
                        "Bu chat hozir tashqi manba sifatida kuzatilyapti. Avval manbani to'xtating.",
                        cancelOnlyButtons());
                return false;
            }
            String chatType =
                    forwardedType != null
                            ? normalizeTelegramType(forwardedType, numericId)
                            : inferTypeById(numericId);
            String title =
                    forwardedTitle != null && !forwardedTitle.isBlank()
                            ? forwardedTitle.trim()
                            : "Chat " + numericId;
            preRegisterWaitingAdmin(
                    numericId,
                    chatType,
                    title,
                    null,
                    actorTelegramId,
                    actorUsername,
                    false,
                    false,
                    "bot hali qo'shilmagan");
            return true;
        }

        // @username where bot isn't a member yet: resolve via public lookup if available.
        Optional<PublicChatInfo> publicOpt =
                publicChatLookupPort != null
                        ? publicChatLookupPort.lookupPublicChat(chat)
                        : Optional.empty();
        if (publicOpt.isPresent()) {
            PublicChatInfo info = publicOpt.get();
            if (isExternalSourceActive(info.chatId())) {
                notificationPort.sendToAdminChat(
                        "Bu chat hozir tashqi manba sifatida kuzatilyapti. Avval manbani to'xtating.",
                        cancelOnlyButtons());
                return false;
            }
            String chatType = normalizeTelegramType(info.sourceType(), info.chatId());
            preRegisterWaitingAdmin(
                    info.chatId(),
                    chatType,
                    info.title(),
                    info.username(),
                    actorTelegramId,
                    actorUsername,
                    false,
                    false,
                    "bot hali qo'shilmagan");
            return true;
        }

        notificationPort.sendToAdminChat(
                "Ommaviy guruh/kanal topilmadi: "
                        + chat
                        + ".\nAgar yopiq guruh/kanal bo'lsa, raqamli Chat ID (-100...) yuboring"
                        + " yoki undan biror xabar forward qiling.",
                cancelOnlyButtons());
        return false;
    }

    /** Re-checks Telegram bot rights for a specific monitored chat and auto-activates if ready. */
    public void recheckChat(TelegramCallbackReceivedEvent event, UUID chatId) {
        if (monitoredChatPort == null) {
            answer(event, "Holat tekshirilmadi", true);
            return;
        }
        Optional<MonitoredChat> found = monitoredChatPort.findById(chatId);
        if (found.isEmpty()) {
            answer(event, "Chat topilmadi", true);
            return;
        }
        MonitoredChat chat = found.get();
        Optional<GroupAccess> accessOpt;
        try {
            accessOpt = groupAccess.find(String.valueOf(chat.telegramChatId()));
        } catch (GroupAccessUnavailableException ex) {
            answer(event, NO_ANSWER, true);
            return;
        }
        if (accessOpt.isEmpty()) {
            monitoredChatPort.updateMetadata(
                    chat.id(), null, null, null, false, false, Optional.empty());
            answer(event, "Bot hali bu chatda emas — WAITING_ADMIN qolmoqda", true);
            return;
        }
        GroupAccess access = accessOpt.get();
        String chatType = normalizeTelegramType(access.type(), access.chatId());
        String title =
                access.title() != null && !access.title().isBlank() ? access.title() : chat.title();
        boolean ready = isReadyForMonitoring(chatType, access.admin(), access.canBanMembers());

        if (ready && chat.status() == MonitoredChatStatus.WAITING_ADMIN) {
            MonitoredChat approved =
                    monitoredChatPort.approve(
                            chat.id(),
                            event.fromTelegramUserId(),
                            chat.alertChatId() != null
                                    ? chat.alertChatId()
                                    : properties.telegram().adminChatId(),
                            Optional.empty());
            monitoredChatPort.updateMetadata(
                    chat.id(),
                    title,
                    access.username(),
                    null,
                    true,
                    access.canBanMembers(),
                    Optional.empty());
            ensureLegacyPrimaryIfEmpty(access.chatId(), title);
            recordChatAudit(
                    event.fromTelegramUserId(),
                    event.fromUsername(),
                    "MONITORED_CHAT_AUTO_ACTIVATED",
                    approved.id(),
                    approved.telegramChatId(),
                    "RECHECK_BUTTON");
            answer(event, "✅ Bot admin! Kuzatuv boshlandi", false);
            notificationPort.editChatMessage(
                    event.chatId(),
                    event.messageId(),
                    "✅ Kuzatuv avtomatik boshlandi!\n\n"
                            + "Chat: "
                            + title
                            + "\nTuri: "
                            + chatType
                            + " | ID: "
                            + access.chatId()
                            + "\nBot huquqi: "
                            + formatAccessRights(access),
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
            return;
        }
        monitoredChatPort.updateMetadata(
                chat.id(),
                title,
                access.username(),
                null,
                access.admin(),
                access.canBanMembers(),
                Optional.empty());
        if (ready) {
            answer(event, "✅ Huquqlar to'liq: " + formatAccessRights(access), false);
        } else {
            answer(
                    event,
                    access.admin()
                            ? "⚠️ \"Ban users\" huquqi hali yoqilmagan"
                            : "⚠️ Bot hali Admin qilinmagan",
                    true);
        }
    }

    /** {@code /unlink_group} */
    public void requestUnlink() {
        Optional<LinkedGroup> current = groupProvider.linkedGroup();
        if (current.isEmpty()) {
            notificationPort.sendToAdminChat("Hech qaysi guruh kuzatilmayapti.");
            return;
        }
        ask(
                "Kuzatuv to'xtatilsinmi?\n"
                        + describe(current.get())
                        + "\n\nBu guruhdagi nusxalar aniqlanmaydi va BAN ishlamaydi, toki guruh"
                        + " qayta yoqilmaguncha.",
                "Kuzatuvni to'xtatish",
                UNLINK,
                current.get().chatId());
    }

    /** An admin has just made the bot an administrator of this group or channel. */
    public void offerLink(long chatId, String title) {
        if (monitoredChatPort != null) {
            Optional<MonitoredChat> existing = monitoredChatPort.findByTelegramChatId(chatId);
            if (existing.isPresent() && existing.get().status() == MonitoredChatStatus.ACTIVE) {
                return;
            }
        }
        String chatType = inferTypeById(chatId);
        String username = null;
        boolean botAdmin = true;
        boolean botCanBan = true;
        try {
            Optional<GroupAccess> access = groupAccess.find(String.valueOf(chatId));
            if (access.isPresent()) {
                GroupAccess group = access.get();
                chatType = normalizeTelegramType(group.type(), group.chatId());
                username = group.username();
                botAdmin = group.admin();
                botCanBan = group.canBanMembers();
                if (group.title() != null && !group.title().isBlank()) {
                    title = group.title();
                }
                if (!isReadyForMonitoring(chatType, botAdmin, botCanBan)) {
                    preRegisterWaitingAdmin(
                            chatId,
                            chatType,
                            title,
                            username,
                            null,
                            null,
                            botAdmin,
                            botCanBan,
                            "Admin, lekin \"Ban users\" huquqi yo'q");
                    return;
                }
            }
        } catch (GroupAccessUnavailableException ignored) {
            // Fall through and offer confirmation; rights are re-checked on confirm.
        }
        String rightsLine =
                botCanBan ? "\nBot huquqi: ✅ Admin (Ban users yoqilgan)" : "\nBot huquqi: ✅ Admin";
        askToLink(
                "🛡 Bot yangi " + typeLabel(chatType) + " ga Admin qilib qo'shildi:" + rightsLine,
                chatId,
                title);
    }

    public void link(TelegramCallbackReceivedEvent event, String payload) {
        Optional<Long> target = parse(payload);
        if (target.isEmpty()) {
            answer(event, "Bu tugma muddati tugagan. Qayta qo'shing.", true);
            return;
        }
        long chatId = target.get();
        Optional<GroupAccess> accessOpt;
        try {
            accessOpt = groupAccess.find(String.valueOf(chatId));
        } catch (GroupAccessUnavailableException ex) {
            answer(event, NO_ANSWER, true);
            return;
        }
        if (accessOpt.isPresent()) {
            GroupAccess g = accessOpt.get();
            String chatType = normalizeTelegramType(g.type(), g.chatId());
            if (isReadyForMonitoring(chatType, g.admin(), g.canBanMembers())) {
                activateChat(
                        g.chatId(),
                        chatType,
                        g.title(),
                        g.username(),
                        event.fromTelegramUserId(),
                        event.fromUsername(),
                        g.admin(),
                        g.canBanMembers());
                answer(event, "Qo'shildi va faol: " + g.chatId(), false);
                return;
            }
            preRegisterWaitingAdmin(
                    g.chatId(),
                    chatType,
                    g.title(),
                    g.username(),
                    event.fromTelegramUserId(),
                    event.fromUsername(),
                    g.admin(),
                    g.canBanMembers(),
                    g.admin()
                            ? "Admin, lekin \"Ban users\" huquqi yo'q"
                            : "oddiy a'zo (Admin emas)");
            answer(event, "WAITING_ADMIN sifatida saqlandi", false);
            return;
        }
        preRegisterWaitingAdmin(
                chatId,
                inferTypeById(chatId),
                "Chat " + chatId,
                null,
                event.fromTelegramUserId(),
                event.fromUsername(),
                false,
                false,
                "bot hali qo'shilmagan");
        answer(event, "WAITING_ADMIN sifatida saqlandi", false);
    }

    public void unlink(TelegramCallbackReceivedEvent event, String payload) {
        Optional<Long> target = parse(payload);
        Optional<LinkedGroup> current = groupProvider.linkedGroup();
        if (target.isEmpty()
                || current.isEmpty()
                || current.get().chatId() != target.get().longValue()) {
            answer(event, "Bu tugma eskirgan. Hozirgi holat: /group", true);
            return;
        }
        linkUseCase.unlinkGroup();
        audit(event, "MONITORED_GROUP_UNLINKED", current.get(), null);
        answer(event, "Kuzatuv to'xtatildi", false);
        notificationPort.editChatMessage(
                event.chatId(),
                event.messageId(),
                "⏸ Kuzatuv to'xtatildi:\n"
                        + describe(current.get())
                        + "\n\nQayta yoqish uchun guruhni menyudan yoki /set_group "
                        + current.get().chatId()
                        + " bilan qo'shing.",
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
    }

    public void followMigration(GroupMigratedEvent event) {
        linkUseCase.migrateGroup(event.oldChatId(), event.newChatId(), event.title());
        notificationPort.sendToAdminChat(
                "Kuzatilayotgan guruh superguruhga aylandi, kuzatuv davom etmoqda.\nYangi chat ID: "
                        + event.newChatId());
    }

    /** Only a group the bot was just added to by somebody who is not an admin of the bot. */
    public void leaveForeignGroup(long chatId) {
        try {
            groupAccess.leave(chatId);
            log.info("Left chatId={}, to which a stranger had added the bot", chatId);
        } catch (RuntimeException ex) {
            log.warn("Could not leave chatId={}: {}", chatId, LogSanitizer.describe(ex));
        }
    }

    private void activateChat(
            long chatId,
            String chatType,
            String title,
            String username,
            Long actorTelegramId,
            String actorUsername,
            boolean botIsAdmin,
            boolean botCanBan) {
        UUID savedId = null;
        if (monitoredChatPort != null) {
            MonitoredChat saved =
                    monitoredChatPort.ensureActiveChat(
                            chatId,
                            chatType,
                            title,
                            username,
                            actorTelegramId,
                            botIsAdmin,
                            botCanBan);
            savedId = saved.id();
        }
        ensureLegacyPrimaryIfEmpty(chatId, title);
        recordChatAudit(
                actorTelegramId,
                actorUsername,
                "MONITORED_GROUP_LINKED",
                savedId,
                chatId,
                "ACTIVE");
        String rightsText =
                botCanBan
                        ? "✅ Admin (Ban users yoqilgan)"
                        : "✅ Admin (kanal — eslatma: Ban users tekshiring)";
        notificationPort.sendToAdminChat(
                "✅ Kuzatuv faol ishga tushdi!\n\n"
                        + "Chat: "
                        + title
                        + (username != null ? " (@" + username + ")" : "")
                        + "\nTuri: "
                        + chatType
                        + " | ID: "
                        + chatId
                        + "\nBot huquqi: "
                        + rightsText,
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
    }

    private void preRegisterWaitingAdmin(
            long chatId,
            String chatType,
            String title,
            String username,
            Long actorTelegramId,
            String actorUsername,
            boolean botIsAdmin,
            boolean botCanBan,
            String stateLabel) {
        UUID savedId = null;
        String shortId = null;
        if (monitoredChatPort != null) {
            MonitoredChat saved =
                    monitoredChatPort.registerWaitingAdmin(
                            new RegisterWaitingAdminCommand(
                                    chatId,
                                    chatType,
                                    title,
                                    username,
                                    actorTelegramId,
                                    actorUsername,
                                    actorUsername != null ? "@" + actorUsername : null,
                                    botIsAdmin,
                                    botCanBan));
            savedId = saved.id();
            shortId = saved.id().toString().substring(0, 8);
        }
        recordChatAudit(
                actorTelegramId,
                actorUsername,
                "MONITORED_CHAT_PRE_REGISTERED",
                savedId,
                chatId,
                stateLabel);
        String botUser = groupAccess.botUsername().orElse(DEFAULT_BOT_USERNAME);
        String text =
                "⏳ Ro'yxatga qo'shildi — Admin huquqi kutilmoqda\n\n"
                        + "Chat: "
                        + title
                        + (username != null ? " (@" + username + ")" : "")
                        + "\nTuri: "
                        + chatType
                        + " | ID: "
                        + chatId
                        + "\nJoriy holat: "
                        + stateLabel
                        + "\n\nGuruh/kanal egasi @"
                        + botUser
                        + " ni \"Ban users\" huquqi bilan Admin qilishi bilanoq kuzatuv AVTOMATIK"
                        + " boshlanadi — qayta qo'shish shart emas.";
        List<List<NoticeButton>> buttons =
                shortId != null
                        ? List.of(
                                List.of(
                                        NoticeButton.callback(
                                                "🔄 Huquqni qayta tekshirish",
                                                callbackTokens.signAdminCallback(
                                                        AdminBotMenuService.MENU_GROUP,
                                                        "chk:" + shortId))),
                                List.of(
                                        NoticeButton.callback(
                                                "🗑 O'chirish",
                                                callbackTokens.signAdminCallback(
                                                        AdminBotMenuService.MENU_GROUP,
                                                        "del:" + shortId)),
                                        NoticeButton.callback(
                                                "🛡 Guruhlar ro'yxati",
                                                callbackTokens.signAdminCallback(
                                                        AdminBotMenuService.MENU_GROUP, "view"))))
                        : List.of(
                                List.of(
                                        NoticeButton.callback(
                                                "🛡 Guruhlar ro'yxati",
                                                callbackTokens.signAdminCallback(
                                                        AdminBotMenuService.MENU_GROUP, "view"))));
        notificationPort.sendToAdminChat(text, buttons);
    }

    private void ensureLegacyPrimaryIfEmpty(long chatId, String title) {
        if (groupProvider.linkedGroup().isEmpty() && linkUseCase != null) {
            try {
                linkUseCase.linkGroup(chatId, title);
            } catch (IllegalArgumentException ignored) {
                // Multi-tenant monitored_chats entry is already stored.
            }
        }
    }

    private boolean isExternalSourceActive(long chatId) {
        return externalSources.listActive().stream()
                .anyMatch(source -> source.telegramChatId() == chatId);
    }

    private List<List<NoticeButton>> cancelOnlyButtons() {
        return List.of(
                List.of(
                        NoticeButton.callback(
                                "❌ Bekor qilish",
                                callbackTokens.signAdminCallback(
                                        AdminBotMenuService.PROMPT_CANCEL, "group"))));
    }

    private void askToLink(String heading, long chatId, String title) {
        ask(
                heading
                        + "\nNomi: "
                        + title
                        + "\nChat ID: "
                        + chatId
                        + "\n\nShu chat kuzatuvga qo'shilsinmi?",
                "Ha, kuzatuvni yoqish",
                LINK,
                chatId);
    }

    private void ask(String text, String confirm, char action, long chatId) {
        String payload = chatId + ":" + Long.toString(clock.instant().getEpochSecond(), 36);
        notificationPort.sendToChat(
                properties.telegram().adminChatId(),
                text,
                List.of(
                        List.of(
                                NoticeButton.callback(
                                        confirm, callbackTokens.signAdminCallback(action, payload)),
                                NoticeButton.callback(
                                        "❌ Bekor qilish",
                                        callbackTokens.signAdminCallback(CANCEL, payload)))));
    }

    static boolean isReadyForMonitoring(String chatType, boolean botIsAdmin, boolean botCanBan) {
        if (!botIsAdmin) {
            return false;
        }
        if ("CHANNEL".equalsIgnoreCase(chatType)) {
            return true;
        }
        return botCanBan;
    }

    private static String normalizeChatInput(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.startsWith("https://t.me/") || trimmed.startsWith("http://t.me/")) {
            trimmed = trimmed.replaceFirst("^https?://t\\.me/", "");
            int slash = trimmed.indexOf('/');
            if (slash >= 0) {
                trimmed = trimmed.substring(0, slash);
            }
            if (!trimmed.startsWith("@") && !trimmed.startsWith("+")) {
                trimmed = "@" + trimmed;
            }
        }
        return trimmed;
    }

    private static String normalizeTelegramType(String raw, long chatId) {
        if (raw == null || raw.isBlank()) {
            return inferTypeById(chatId);
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "CHANNEL" -> "CHANNEL";
            case "SUPERGROUP" -> "SUPERGROUP";
            case "GROUP" -> "GROUP";
            default -> inferTypeById(chatId);
        };
    }

    private static String inferTypeById(long chatId) {
        return chatId <= -1_000_000_000_000L ? "SUPERGROUP" : "GROUP";
    }

    private static String typeLabel(String chatType) {
        return "CHANNEL".equalsIgnoreCase(chatType) ? "kanal" : "guruh";
    }

    private static String formatStoredRights(MonitoredChat c) {
        if (!c.botIsAdmin()) {
            return "Admin kutilmoqda";
        }
        if ("CHANNEL".equalsIgnoreCase(c.chatType())) {
            return c.botCanBan() ? "Admin (Ban bor)" : "Admin";
        }
        return c.botCanBan() ? "Admin (Ban bor)" : "Ban users yo'q";
    }

    private static String formatAccessRights(GroupAccess access) {
        if (!access.admin()) {
            return "admin emas";
        }
        if (access.isChannel()) {
            return access.canBanMembers() ? "Admin (Ban users bor)" : "Admin";
        }
        return access.canBanMembers() ? "Admin (Ban users bor)" : "Admin, lekin Ban users yo'q";
    }

    private static String rights(GroupAccess access) {
        return formatAccessRights(access);
    }

    private static String describe(LinkedGroup group) {
        return (group.title() != null ? group.title() + " " : "") + "(" + group.chatId() + ")";
    }

    private void answer(TelegramCallbackReceivedEvent event, String text, boolean alert) {
        notificationPort.answerCallback(event.callbackQueryId(), text, alert);
    }

    private void audit(
            TelegramCallbackReceivedEvent event,
            String action,
            LinkedGroup before,
            LinkedGroup after) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("before", before != null ? before.chatId() : 0L);
        details.put("after", after != null ? after.chatId() : 0L);
        auditUseCase.record(
                new AdminAction(
                        event.fromTelegramUserId(),
                        event.fromUsername(),
                        "ADMIN",
                        action,
                        null,
                        details));
    }

    private void recordChatAudit(
            Long actorId,
            String actorUsername,
            String action,
            UUID monitoredChatId,
            long telegramChatId,
            String note) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (monitoredChatId != null) {
            details.put("monitoredChatId", monitoredChatId.toString());
        }
        details.put("telegramChatId", telegramChatId);
        details.put("state", note);
        auditUseCase.record(
                new AdminAction(
                        actorId,
                        actorUsername != null ? "@" + actorUsername : "admin",
                        "ADMIN",
                        action,
                        null,
                        details));
    }

    /** Payload {@code <chatId>:<issued epoch seconds, base 36>}; empty when malformed/expired. */
    private Optional<Long> parse(String payload) {
        int sep = payload.lastIndexOf(':');
        if (sep <= 0) {
            return Optional.empty();
        }
        try {
            long chatId = Long.parseLong(payload.substring(0, sep));
            Instant issued = Instant.ofEpochSecond(Long.parseLong(payload.substring(sep + 1), 36));
            Instant now = clock.instant();
            boolean valid =
                    !issued.isAfter(now.plus(Duration.ofMinutes(5)))
                            && !now.isAfter(issued.plus(PROMPT_TTL));
            return valid ? Optional.of(chatId) : Optional.empty();
        } catch (NumberFormatException ex) {
            return Optional.empty();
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
}
