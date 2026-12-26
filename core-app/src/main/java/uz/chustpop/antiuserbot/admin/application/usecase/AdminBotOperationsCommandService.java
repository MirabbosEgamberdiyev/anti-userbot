package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.AuthRelayResult;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.WorkerControlStatus;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

/**
 * Handles imperative admin slash commands with arguments: external sources CRUD, whitelist
 * management, and TDLib worker status/auth relay.
 */
@Service
public class AdminBotOperationsCommandService {

    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(TASHKENT_ZONE);

    private final AdminNotificationPort notificationPort;
    private final ManageExternalSourcesUseCase externalSourcesUseCase;
    private final MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase;
    private final ManageWhitelistUseCase whitelistUseCase;
    private final MemberQueryPort memberQueryPort;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final TelegramPublicChatLookupPort publicChatLookupPort;
    private final WorkerControlPort workerControlPort;

    public AdminBotOperationsCommandService(
            AdminNotificationPort notificationPort,
            ManageExternalSourcesUseCase externalSourcesUseCase,
            MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase,
            ManageWhitelistUseCase whitelistUseCase,
            MemberQueryPort memberQueryPort,
            MonitoredGroupProvider monitoredGroupProvider,
            TelegramPublicChatLookupPort publicChatLookupPort,
            WorkerControlPort workerControlPort) {
        this.notificationPort = notificationPort;
        this.externalSourcesUseCase = externalSourcesUseCase;
        this.workerHeartbeatUseCase = workerHeartbeatUseCase;
        this.whitelistUseCase = whitelistUseCase;
        this.memberQueryPort = memberQueryPort;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.publicChatLookupPort = publicChatLookupPort;
        this.workerControlPort = workerControlPort;
    }

    public void addSource(String[] parts) {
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
        if (chatId != null && monitoredGroupProvider.isMonitored(chatId)) {
            refuseWatchedGroupAsSource();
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
        if (monitoredGroupProvider.isMonitored(info.chatId())) {
            refuseWatchedGroupAsSource();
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
                "Tashqi manba qo'shildi: "
                        + saved.title()
                        + (saved.username() != null ? " (@" + saved.username() + ")" : "")
                        + " | chatId="
                        + saved.telegramChatId()
                        + " | id="
                        + saved.id().toString().substring(0, 8));
    }

    public void updateSourceStatus(String[] parts, String newStatus) {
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
        if ("ACTIVE".equals(newStatus)
                && monitoredGroupProvider.isMonitored(match.get().telegramChatId())) {
            refuseWatchedGroupAsSource();
            return;
        }
        ExternalSourceView updated =
                externalSourcesUseCase.updateStatus(
                        match.get().id(), newStatus, Optional.of(match.get().version()));
        notificationPort.sendToAdminChat(
                "Manba holati yangilandi: " + updated.title() + " -> " + updated.status());
    }

    public void addWhitelist(String[] parts, AdminChatCommandEvent event) {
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

    public void removeWhitelist(String[] parts, AdminChatCommandEvent event) {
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

    public void sendTdlibStatus() {
        notificationPort.sendToAdminChat(formatWorkerLine());
    }

    public void submitTdlibCode(String[] parts, AdminChatCommandEvent event) {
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

    public void submitTdlibPassword(String[] parts, AdminChatCommandEvent event) {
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

    public String formatWorkerLine() {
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
        if (!workerControlPort.isConfigured() && dbOpt.isEmpty()) {
            return "TDLib worker o'chirilgan (TDLIB_ENABLED=false)";
        }
        return "TDLib worker: signal hali kelmagan";
    }

    private void refuseWatchedGroupAsSource() {
        notificationPort.sendToAdminChat(
                "Bu asosiy guruh, u allaqachon kuzatilmoqda. Tashqi manba sifatida boshqa guruh yoki"
                        + " kanal qo'shiladi.");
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
}
