package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccess;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccessUnavailableException;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMigratedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;

/** Lets admins choose, see and drop the one group the bot watches. Every change is confirmed. */
@Service
public class MonitoredGroupControlService {

    static final char LINK = 'L';
    static final char UNLINK = 'U';
    static final char CANCEL = 'X';

    /** A button of a question is valid for this long after the question was sent. */
    static final Duration PROMPT_TTL = Duration.ofHours(24);

    private static final Logger log = LoggerFactory.getLogger(MonitoredGroupControlService.class);
    private static final String NO_ANSWER = "Telegram javob bermadi, birozdan keyin qayta urining.";

    private final AdminNotificationPort notificationPort;
    private final LinkMonitoredGroupUseCase linkUseCase;
    private final MonitoredGroupProvider groupProvider;
    private final ManageExternalSourcesUseCase externalSources;
    private final GroupAccessPort groupAccess;
    private final CallbackTokenService callbackTokens;
    private final RecordAdminActionUseCase auditUseCase;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public MonitoredGroupControlService(
            AdminNotificationPort notificationPort,
            LinkMonitoredGroupUseCase linkUseCase,
            MonitoredGroupProvider groupProvider,
            ManageExternalSourcesUseCase externalSources,
            GroupAccessPort groupAccess,
            CallbackTokenService callbackTokens,
            RecordAdminActionUseCase auditUseCase,
            AntiUserbotProperties properties,
            Clock clock) {
        this.notificationPort = notificationPort;
        this.linkUseCase = linkUseCase;
        this.groupProvider = groupProvider;
        this.externalSources = externalSources;
        this.groupAccess = groupAccess;
        this.callbackTokens = callbackTokens;
        this.auditUseCase = auditUseCase;
        this.properties = properties;
        this.clock = clock;
    }

    /** {@code /group} */
    public void showGroup() {
        notificationPort.sendToAdminChat(formatGroupDetails(true));
    }

    /** Formats the current monitored group card for the interactive menu or {@code /group}. */
    public String formatGroupDetails(boolean includeSlashHints) {
        Optional<LinkedGroup> current = groupProvider.linkedGroup();
        if (current.isEmpty()) {
            return includeSlashHints
                    ? "Hech qaysi guruh kuzatilmayapti.\nTanlash: /set_group <chatId|@username>"
                    : "🛡 Hech qaysi guruh kuzatilmayapti (ULANMAGAN)\n\n"
                            + "Kuzatuvni boshlash uchun:\n"
                            + "1) Botni guruhingizga Admin qiling (\"Ban users\" huquqi bilan).\n"
                            + "2) Pastdagi \"➕ Guruhni ulash\" tugmasini bosing yoki guruhdan"
                            + " xabar forward qiling.";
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
                        + "\n\nAlmashtirish: /set_group <chatId|@username>"
                        + "\nTo'xtatish: /unlink_group"
                : base;
    }

    /** Short one-line summary of the watched group's live bot rights for the main hub. */
    public String shortRightsSummary() {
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

    /** {@code /set_group <chatId|@username>} */
    public void requestGroup(String[] parts) {
        if (parts.length < 2) {
            notificationPort.sendToAdminChat(
                    "Format: /set_group <chatId|@username>\nMasalan: /set_group -1001234567890");
            return;
        }
        requestGroupTarget(parts[1].trim());
    }

    /** Validates a target group by {@code chatId} or {@code @username} and asks to confirm. */
    public void requestGroupTarget(String chat) {
        if (chat == null || !chat.matches("-\\d{1,18}|@\\w{4,32}")) {
            notificationPort.sendToAdminChat(
                    "Guruh chatId (manfiy son, masalan -1001234567890) yoki @username kiriting.");
            return;
        }
        Optional<GroupAccess> access;
        try {
            access = groupAccess.find(chat);
        } catch (GroupAccessUnavailableException ex) {
            notificationPort.sendToAdminChat(NO_ANSWER);
            return;
        }
        Optional<String> problem = problemWith(access);
        if (problem.isPresent()) {
            notificationPort.sendToAdminChat(problem.get());
            return;
        }
        GroupAccess group = access.orElseThrow();
        if (groupProvider.isMonitored(group.chatId())) {
            notificationPort.sendToAdminChat("Bu guruh allaqachon kuzatilmoqda: /group");
            return;
        }
        askToLink("Kuzatiladigan guruhni tanladingiz:", group.chatId(), group.title());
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
                        + " qayta tanlanmaguncha.",
                "Kuzatuvni to'xtatish",
                UNLINK,
                current.get().chatId());
    }

    /** An admin has just made the bot an administrator of this group. */
    public void offerLink(long chatId, String title) {
        String rightsLine = "";
        try {
            Optional<GroupAccess> access = groupAccess.find(String.valueOf(chatId));
            if (access.isPresent()) {
                GroupAccess group = access.get();
                if (!group.canBanMembers()) {
                    notificationPort.sendToAdminChat(
                            "⚠️ Bot yangi guruhga admin qilib qo'shildi, lekin \"Ban users\""
                                    + " (Foydalanuvchilarni bloklash) huquqi berilmagan:\n"
                                    + "Nomi: "
                                    + group.title()
                                    + "\nChat ID: "
                                    + group.chatId()
                                    + "\n\nQadamlar:\n"
                                    + "1) Guruh sozlamalari → Administratorlar → PosbonOnlineBot\n"
                                    + "2) \"Ban users\" (Bloklash) huquqini yoqing\n"
                                    + "3) So'ng /set_group "
                                    + group.chatId()
                                    + " yoki menyudan \"🛡 Kuzatilayotgan guruh\" orqali ulang.");
                    return;
                }
                rightsLine = "\nBot huquqi: ✅ Admin (Ban users yoqilgan)";
            }
        } catch (GroupAccessUnavailableException ignored) {
            // Fall through and offer the confirmation prompt; rights are re-checked on confirm.
        }
        askToLink("🛡 Bot yangi guruhga Admin qilib qo'shildi:" + rightsLine, chatId, title);
    }

    public void link(TelegramCallbackReceivedEvent event, String payload) {
        Optional<Long> target = parse(payload);
        if (target.isEmpty()) {
            answer(event, "Bu tugma muddati tugagan. /set_group bilan qayta tanlang.", true);
            return;
        }
        long chatId = target.get();
        if (groupProvider.isMonitored(chatId)) {
            answer(event, "Bu guruh allaqachon kuzatilmoqda", true);
            return;
        }
        Optional<GroupAccess> access;
        try {
            access = groupAccess.find(String.valueOf(chatId));
        } catch (GroupAccessUnavailableException ex) {
            answer(event, NO_ANSWER, true);
            return;
        }
        Optional<String> problem = problemWith(access);
        if (problem.isPresent()) {
            answer(event, "Guruh ulanmadi", true);
            notificationPort.sendToAdminChat(problem.get());
            return;
        }
        Optional<LinkedGroup> before = groupProvider.linkedGroup();
        LinkedGroup linked = linkUseCase.linkGroup(chatId, access.orElseThrow().title());
        audit(event, "MONITORED_GROUP_LINKED", before.orElse(null), linked);
        answer(event, "Guruh ulandi: " + linked.chatId(), false);
        notificationPort.sendToAdminChat(
                "Endi shu guruh kuzatiladi:\n"
                        + describe(linked)
                        + before.map(g -> "\n\nEndi kuzatilmaydi:\n" + describe(g)).orElse(""));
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
        notificationPort.sendToAdminChat(
                "Kuzatuv to'xtatildi:\n"
                        + describe(current.get())
                        + "\n\nQayta yoqish: /set_group "
                        + current.get().chatId());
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

    private void askToLink(String heading, long chatId, String title) {
        String replaced =
                groupProvider
                        .linkedGroup()
                        .map(
                                g ->
                                        "\n\nDIQQAT: hozir boshqa guruh kuzatilyapti:\n"
                                                + describe(g)
                                                + "\nYangisi ulansa, uni kuzatish to'xtaydi va"
                                                + " undagi ogohlantirish tugmalari ishlamay qoladi.")
                        .orElse("");
        ask(
                heading
                        + "\nNomi: "
                        + title
                        + "\nChat ID: "
                        + chatId
                        + replaced
                        + "\n\nShu guruh kuzatilsinmi?",
                "Ha, shu guruh kuzatilsin",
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
                                        "Bekor qilish",
                                        callbackTokens.signAdminCallback(CANCEL, payload)))));
    }

    private Optional<String> problemWith(Optional<GroupAccess> access) {
        if (access.isEmpty()) {
            return Optional.of(
                    "Bot bu guruhni ko'rmayapti. Avval botni guruhga qo'shib, \"Ban users\" huquqi"
                            + " bilan Admin qiling.");
        }
        GroupAccess group = access.get();
        if (!group.isGroup()) {
            return Optional.of(
                    "Bu guruh emas. Kanalni tashqi manba sifatida kuzatish mumkin: /add_source "
                            + group.chatId());
        }
        if (externalSources.listActive().stream()
                .anyMatch(source -> source.telegramChatId() == group.chatId())) {
            return Optional.of(
                    "Bu guruh tashqi manba sifatida kuzatilyapti. Avval: /pause_source "
                            + group.chatId());
        }
        if (!group.admin()) {
            return Optional.of(
                    "Bot bu guruhda admin emas: "
                            + group.title()
                            + ". Uni \"Ban users\" huquqi bilan Admin qiling va qayta urining.");
        }
        if (!group.canBanMembers()) {
            return Optional.of(
                    "Botda \"Ban users\" huquqi yo'q: "
                            + group.title()
                            + ". Usiz BAN ishlamaydi. Huquqni bering va qayta urining.");
        }
        return Optional.empty();
    }

    private static String rights(GroupAccess access) {
        if (!access.admin()) {
            return "admin EMAS, kuzatuv to'liq ishlamaydi";
        }
        return access.canBanMembers() ? "admin, ban qila oladi" : "admin, lekin ban qila OLMAYDI";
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
}
