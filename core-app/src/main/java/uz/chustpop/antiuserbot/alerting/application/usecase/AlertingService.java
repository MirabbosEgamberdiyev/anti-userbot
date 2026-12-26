package uz.chustpop.antiuserbot.alerting.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository.DigestRow;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository.NewAdminAlert;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository.StoredAlert;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository;
import uz.chustpop.antiuserbot.alerting.domain.AdminAlertFormatter;
import uz.chustpop.antiuserbot.alerting.domain.AdminAlertFormatter.AlertRenderModel;
import uz.chustpop.antiuserbot.alerting.domain.AlertEscalationFormatter;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class AlertingService implements AlertUpdatePort {

    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(TASHKENT_ZONE);

    private final AdminAlertRepository alertRepository;
    private final OutboxTaskRepository outboxRepository;
    private final MemberQueryPort memberQueryPort;
    private final AntiUserbotProperties properties;
    private final DetectionSettingsProvider settingsProvider;
    private final Clock clock;

    public AlertingService(
            AdminAlertRepository alertRepository,
            OutboxTaskRepository outboxRepository,
            MemberQueryPort memberQueryPort,
            AntiUserbotProperties properties,
            DetectionSettingsProvider settingsProvider,
            Clock clock) {
        this.alertRepository = alertRepository;
        this.outboxRepository = outboxRepository;
        this.memberQueryPort = memberQueryPort;
        this.properties = properties;
        this.settingsProvider = settingsProvider;
        this.clock = clock;
    }

    @Transactional
    public void handleRiskEvaluated(RiskEvaluatedEvent event) {
        if (!event.notifyImmediate()) {
            return;
        }
        Instant now = clock.instant();
        alertRepository.lockMemberAlerts(event.memberId());

        // Check 7-day watch mute: stay silent unless risk level escalated above the watched level
        Optional<StoredAlert> watchAlert =
                alertRepository.findLatestWatchAlert(event.memberId(), now);
        if (watchAlert.isPresent()
                && !isRiskEscalated(watchAlert.get().riskLevel(), event.riskLevel())) {
            return;
        }

        Optional<MemberSnapshot> memberOpt = memberQueryPort.findById(event.memberId());
        if (memberOpt.isEmpty()) {
            return;
        }
        MemberSnapshot member = memberOpt.get();
        List<String> previousUsernames = memberQueryPort.findPreviousUsernames(member.id());

        Optional<StoredAlert> existingWindowAlert =
                alertRepository.findActiveWindowAlert(event.memberId(), now);
        if (existingWindowAlert.isPresent()
                && "BANNED".equals(existingWindowAlert.get().resolutionStatus())) {
            return;
        }
        UUID excludeId = existingWindowAlert.map(StoredAlert::id).orElse(null);
        long priorAlerts = alertRepository.countPriorAlertsForMember(event.memberId(), excludeId);

        String rendered =
                AdminAlertFormatter.formatAlert(
                        new AlertRenderModel(
                                event.riskLevel(),
                                event.riskScore(),
                                member.telegramUserId(),
                                member.currentUsername(),
                                previousUsernames,
                                member.firstName(),
                                member.lastName(),
                                member.joinedAt(),
                                member.membershipStatus(),
                                priorAlerts,
                                event.recentEvidences()));

        UUID alertId;
        if (existingWindowAlert.isPresent()) {
            StoredAlert previous = existingWindowAlert.get();
            alertId = previous.id();
            alertRepository.updateAlertContent(
                    alertId, event.riskLevel(), event.riskScore(), rendered, now);
            outboxRepository.enqueue(
                    UuidV7.generate(clock),
                    "DISPATCH_ALERT",
                    alertId,
                    Map.of(
                            "alertId",
                            alertId.toString(),
                            "telegramUserId",
                            member.telegramUserId()),
                    now);
            announceEscalation(previous, event, member, now);
        } else {
            UUID newId = UuidV7.generate(clock);
            int dedupHours = properties.detection().alertDedupHours();
            StoredAlert stored =
                    alertRepository.insertAlert(
                            new NewAdminAlert(
                                    newId,
                                    event.memberId(),
                                    now.getEpochSecond(),
                                    now.plus(Duration.ofHours(dedupHours)),
                                    event.riskLevel(),
                                    event.riskScore(),
                                    properties.telegram().adminChatId(),
                                    rendered,
                                    now));
            alertId = stored.id();
            if (!newId.equals(alertId)) {
                alertRepository.updateAlertContent(
                        alertId, event.riskLevel(), event.riskScore(), rendered, now);
            }
            outboxRepository.enqueue(
                    UuidV7.generate(clock),
                    "DISPATCH_ALERT",
                    alertId,
                    Map.of(
                            "alertId",
                            alertId.toString(),
                            "telegramUserId",
                            member.telegramUserId()),
                    now);
        }
    }

    /** An edit is silent in Telegram, so a raised or reopened alert also gets a new message. */
    private void announceEscalation(
            StoredAlert previous, RiskEvaluatedEvent event, MemberSnapshot member, Instant now) {
        boolean levelRaised = isRiskEscalated(previous.riskLevel(), event.riskLevel());
        boolean reopened =
                !"OPEN".equals(previous.resolutionStatus())
                        && !"WATCHING".equals(previous.resolutionStatus());
        if (previous.telegramMessageId() == null || !(levelRaised || reopened)) {
            return;
        }
        String text =
                AlertEscalationFormatter.format(
                        levelRaised,
                        previous.riskLevel(),
                        event.riskLevel(),
                        event.riskScore(),
                        member.telegramUserId(),
                        member.currentUsername());
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "SEND_NOTICE",
                previous.id(),
                Map.of(
                        "chatId",
                        previous.adminChatId(),
                        "text",
                        text,
                        "replyToMessageId",
                        previous.telegramMessageId(),
                        "mustDeliver",
                        true),
                now);
    }

    @Transactional
    public void sendDailyDigest() {
        if (!alertRepository.tryAcquireDigestLock()) {
            return;
        }
        buildDigestText(clock.instant()).ifPresent(this::sendAdminNotice);
    }

    /** MEDIUM-risk members of the last 24 hours, or empty when there are none. */
    @Transactional(readOnly = true)
    public Optional<String> buildDigestText(Instant now) {
        List<DigestRow> candidates =
                alertRepository.findDigestCandidatesSince(now.minus(Duration.ofHours(24))).stream()
                        .filter(
                                row ->
                                        !settingsProvider
                                                .configuredAdminTelegramIds()
                                                .contains(row.telegramUserId()))
                        .toList();
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder sb = new StringBuilder("Kunlik MEDIUM xavf hisoboti:\n\n");
        for (DigestRow row : candidates) {
            sb.append("- ID: ")
                    .append(row.telegramUserId())
                    .append(
                            row.currentUsername() != null
                                    ? " (@" + row.currentUsername() + ")"
                                    : "")
                    .append(" | Ball: ")
                    .append(row.riskScore())
                    .append(" | ")
                    .append(row.explanation())
                    .append('\n');
        }
        return Optional.of(sb.toString().trim());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AlertTarget> findById(UUID alertId) {
        return alertRepository
                .findById(alertId)
                .map(
                        a ->
                                new AlertTarget(
                                        a.id(),
                                        a.memberId(),
                                        a.adminChatId(),
                                        a.telegramMessageId(),
                                        a.riskLevel(),
                                        a.resolutionStatus(),
                                        a.renderedText(),
                                        a.createdAt(),
                                        a.updatedAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findOpenAlertIdForMember(UUID memberId) {
        return alertRepository
                .findActiveWindowAlert(memberId, clock.instant())
                .filter(
                        a ->
                                "OPEN".equals(a.resolutionStatus())
                                        || "WATCHING".equals(a.resolutionStatus()))
                .map(StoredAlert::id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findAlertToBanForMember(UUID memberId) {
        return alertRepository
                .findActiveWindowAlert(memberId, clock.instant())
                .filter(a -> !"BANNED".equals(a.resolutionStatus()))
                .map(StoredAlert::id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findWatchableAlertIdForMember(UUID memberId) {
        return alertRepository
                .findLatestAlert(memberId)
                .filter(a -> !"BANNED".equals(a.resolutionStatus()))
                .map(StoredAlert::id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findBannedAlertIdForMember(UUID memberId) {
        return alertRepository
                .findLatestAlert(memberId)
                .filter(a -> "BANNED".equals(a.resolutionStatus()))
                .map(StoredAlert::id);
    }

    @Override
    @Transactional
    public void markBannedAndEditMessage(
            UUID alertId, String adminDisplay, Instant decidedAt, boolean includeUnbanButton) {
        Optional<StoredAlert> alertOpt = alertRepository.findById(alertId);
        if (alertOpt.isEmpty()) {
            return;
        }
        StoredAlert alert = alertOpt.get();
        String updatedText =
                alert.renderedText()
                        + "\n\nBAN qilindi — "
                        + adminDisplay
                        + ", "
                        + SHORT_DT.format(decidedAt);
        alertRepository.markResolution(alertId, "BANNED", null, updatedText, decidedAt);
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "EDIT_RESOLVED_ALERT",
                alertId,
                Map.of(
                        "alertId",
                        alertId.toString(),
                        "includeUnbanButton",
                        includeUnbanButton,
                        "resolution",
                        "BANNED"),
                decidedAt);
    }

    @Override
    @Transactional
    public void markUnbannedAndEditMessage(UUID alertId, String adminDisplay, Instant decidedAt) {
        Optional<StoredAlert> alertOpt = alertRepository.findById(alertId);
        if (alertOpt.isEmpty()) {
            return;
        }
        StoredAlert alert = alertOpt.get();
        String updatedText =
                alert.renderedText()
                        + "\n\nBandan chiqarildi — "
                        + adminDisplay
                        + ", "
                        + SHORT_DT.format(decidedAt);
        alertRepository.markResolution(alertId, "UNBANNED", null, updatedText, decidedAt);
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "EDIT_RESOLVED_ALERT",
                alertId,
                Map.of(
                        "alertId",
                        alertId.toString(),
                        "includeUnbanButton",
                        false,
                        "resolution",
                        "UNBANNED"),
                decidedAt);
    }

    @Override
    @Transactional
    public void markResolutionAndEditMessage(
            UUID alertId, String resolutionStatus, Instant watchUntil, String footerLine) {
        Optional<StoredAlert> alertOpt = alertRepository.findById(alertId);
        if (alertOpt.isEmpty()) {
            return;
        }
        StoredAlert alert = alertOpt.get();
        Instant now = clock.instant();
        String updatedText = alert.renderedText() + "\n\n" + footerLine;
        alertRepository.markResolution(alertId, resolutionStatus, watchUntil, updatedText, now);
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "EDIT_RESOLVED_ALERT",
                alertId,
                Map.of(
                        "alertId",
                        alertId.toString(),
                        "includeUnbanButton",
                        false,
                        "resolution",
                        resolutionStatus),
                now);
    }

    @Transactional
    public void handleWatchedGroupChanged(Instant now) {
        alertRepository.closeAllWindows(now);
    }

    @Override
    @Transactional
    public void endWatches(UUID memberId) {
        alertRepository.endWatches(memberId, clock.instant());
    }

    @Override
    @Transactional
    public void sendAdminNotice(String messageText) {
        Instant now = clock.instant();
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "SEND_NOTICE",
                UuidV7.generate(clock),
                Map.of("chatId", properties.telegram().adminChatId(), "text", messageText),
                now);
    }

    @Override
    @Transactional
    public void sendAdminWarning(String messageText) {
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "SEND_NOTICE",
                UuidV7.generate(clock),
                Map.of(
                        "chatId",
                        properties.telegram().adminChatId(),
                        "text",
                        messageText,
                        "mustDeliver",
                        true),
                clock.instant());
    }

    private static boolean isRiskEscalated(String previousLevel, String newLevel) {
        return severityRank(newLevel) > severityRank(previousLevel);
    }

    private static int severityRank(String level) {
        if ("CRITICAL".equalsIgnoreCase(level)) {
            return 3;
        }
        if ("HIGH".equalsIgnoreCase(level)) {
            return 2;
        }
        return 1;
    }
}
