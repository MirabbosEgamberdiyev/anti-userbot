package uz.chustpop.antiuserbot.moderation.application.usecase;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort.AlertTarget;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.HandleModerationCallbackUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ReconcileManualUnbanUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository.NewAuditLog;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository.ActiveBanRecord;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient.ModerationGatewayException;
import uz.chustpop.antiuserbot.moderation.application.port.out.WhitelistRepository;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;
import uz.chustpop.antiuserbot.moderation.domain.MemberNotFoundException;
import uz.chustpop.antiuserbot.moderation.domain.NotAuthorizedAdminException;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.VerifiedCallback;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;
import uz.chustpop.antiuserbot.shared.domain.WhitelistLookup;

@Service
public class ModerationService
        implements HandleModerationCallbackUseCase,
                ExecuteModerationDecisionUseCase,
                ManageWhitelistUseCase,
                ReconcileManualUnbanUseCase,
                WhitelistLookup,
                AuditLogQueryPort,
                ModerationHistoryQueryPort {

    private static final Logger log = LoggerFactory.getLogger(ModerationService.class);
    private static final String MANUAL_UNBAN_ACTOR = "Telegram (qo'lda)";

    /** A younger ban may simply not have reached the membership data yet. */
    private static final Duration BAN_SETTLE_TIME = Duration.ofMinutes(5);

    private final UpdateDeduplicationPort updateDeduplicationPort;
    private final CallbackTokenService callbackTokens;
    private final AlertUpdatePort alertUpdatePort;
    private final MemberQueryPort memberQueryPort;
    private final DetectionSettingsProvider settingsProvider;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final ModerationDecisionRepository decisionRepository;
    private final WhitelistRepository whitelistRepository;
    private final AdminAuditLogRepository auditLogRepository;
    private final TelegramModerationClient telegramModerationClient;
    private final AntiUserbotProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public ModerationService(
            UpdateDeduplicationPort updateDeduplicationPort,
            CallbackTokenService callbackTokens,
            AlertUpdatePort alertUpdatePort,
            MemberQueryPort memberQueryPort,
            DetectionSettingsProvider settingsProvider,
            MonitoredGroupProvider monitoredGroupProvider,
            ModerationDecisionRepository decisionRepository,
            WhitelistRepository whitelistRepository,
            AdminAuditLogRepository auditLogRepository,
            TelegramModerationClient telegramModerationClient,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry,
            Clock clock) {
        this.updateDeduplicationPort = updateDeduplicationPort;
        this.callbackTokens = callbackTokens;
        this.alertUpdatePort = alertUpdatePort;
        this.memberQueryPort = memberQueryPort;
        this.settingsProvider = settingsProvider;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.decisionRepository = decisionRepository;
        this.whitelistRepository = whitelistRepository;
        this.auditLogRepository = auditLogRepository;
        this.telegramModerationClient = telegramModerationClient;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        // Registered at 0 so dashboards and alerts see the series before the first decision.
        for (String decision : new String[] {"BAN", "UNBAN", "WATCH", "FALSE_POSITIVE"}) {
            meterRegistry.counter("moderation_decisions_total", "decision", decision);
        }
        for (String decision : new String[] {"BAN", "UNBAN"}) {
            meterRegistry.counter("moderation_failures_total", "decision", decision);
        }
    }

    @Override
    @Transactional
    public void handleCallback(ModerationCallbackCommand command) {
        // Version '2' callbacks belong to admin setup flows (e.g. linking monitored group)
        if (command.callbackData() != null && command.callbackData().startsWith("2")) {
            return;
        }
        if (!updateDeduplicationPort.markUpdateIfNew(
                command.updateId(), "CALLBACK_QUERY", command.receivedAt())) {
            return;
        }
        Optional<VerifiedCallback> verifiedOpt = callbackTokens.verify(command.callbackData());
        if (verifiedOpt.isEmpty()) {
            log.warn(
                    "Rejected forged callback_data from telegramUserId={}",
                    command.fromTelegramUserId());
            auditLogRepository.append(
                    new NewAuditLog(
                            UuidV7.generate(clock),
                            command.fromTelegramUserId(),
                            command.fromUsername(),
                            "UNKNOWN",
                            "INVALID_CALLBACK_SIGNATURE",
                            null,
                            null,
                            Map.of("chatId", command.chatId()),
                            MDC.get("traceId"),
                            clock.instant()));
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "Noto'g'ri yoki soxta tugma!", true);
            return;
        }

        if (command.chatId() != properties.telegram().adminChatId()
                || !isAuthorizedTelegramAdmin(command.fromTelegramUserId())) {
            log.warn(
                    "Unauthorized moderation callback attempt by telegramUserId={} in chatId={}",
                    command.fromTelegramUserId(),
                    command.chatId());
            auditLogRepository.append(
                    new NewAuditLog(
                            UuidV7.generate(clock),
                            command.fromTelegramUserId(),
                            command.fromUsername(),
                            "UNAUTHORIZED",
                            "UNAUTHORIZED_MODERATION_ATTEMPT",
                            null,
                            null,
                            Map.of(
                                    "chatId",
                                    command.chatId(),
                                    "alertId",
                                    verifiedOpt.get().alertId().toString()),
                            MDC.get("traceId"),
                            clock.instant()));
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "Ruxsat yo'q: siz guruh admini emassiz", true);
            return;
        }

        VerifiedCallback verified = verifiedOpt.get();
        Optional<AlertTarget> alertOpt = alertUpdatePort.findById(verified.alertId());
        if (alertOpt.isEmpty()) {
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "Ogohlantirish topilmadi", true);
            return;
        }
        AlertTarget alert = alertOpt.get();
        // The signed token names the alert; it must also come from that alert's own message, so a
        // token copied into another message or chat cannot act on it.
        if (alert.adminChatId() != command.chatId()
                || (alert.telegramMessageId() != null
                        && command.messageId() != 0L
                        && alert.telegramMessageId() != command.messageId())) {
            log.warn(
                    "Rejected moderation callback bound to another message alertId={} chatId={}",
                    alert.alertId(),
                    command.chatId());
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "Bu tugma ushbu xabarga tegishli emas", true);
            return;
        }
        Instant actionableSince =
                alert.actionableSince() != null ? alert.actionableSince() : alert.createdAt();
        if (verified.action() != CallbackAction.UNBAN
                && actionableSince != null
                && clock.instant()
                        .isAfter(
                                actionableSince.plus(
                                        Duration.ofHours(
                                                properties.ops().alertActionTtlHours())))) {
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "Bu ogohlantirish tugmasi muddati tugagan", true);
            return;
        }
        Optional<MemberSnapshot> targetOpt = memberQueryPort.findById(alert.memberId());
        if (targetOpt.isEmpty()) {
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "A'zo topilmadi", true);
            return;
        }

        String actorDisplay =
                command.fromUsername() != null && !command.fromUsername().isBlank()
                        ? "@" + command.fromUsername()
                        : String.valueOf(command.fromTelegramUserId());

        DecisionResult result =
                executeInternal(
                        new ModerationCommand(
                                targetOpt.get().telegramUserId(),
                                alert.alertId(),
                                toDecisionAction(verified.action()),
                                command.fromTelegramUserId(),
                                actorDisplay,
                                "TELEGRAM_ADMIN",
                                "Telegram inline button",
                                false));

        telegramModerationClient.answerCallbackQuery(
                command.callbackQueryId(), result.message(), result.alreadyCompleted());
    }

    @Override
    @Transactional
    public DecisionResult execute(ModerationCommand command) {
        if (command.verifyTelegramAdmin()
                && (command.actorTelegramUserId() == null
                        || !isAuthorizedTelegramAdmin(command.actorTelegramUserId()))) {
            auditLogRepository.append(
                    new NewAuditLog(
                            UuidV7.generate(clock),
                            command.actorTelegramUserId(),
                            command.actorDisplayName(),
                            command.actorRole(),
                            "UNAUTHORIZED_MODERATION_ATTEMPT",
                            null,
                            command.targetTelegramUserId(),
                            Map.of("action", command.action().name()),
                            MDC.get("traceId"),
                            clock.instant()));
            throw new NotAuthorizedAdminException(
                    "Admin authorization failed for moderation action");
        }
        return executeInternal(command);
    }

    private DecisionResult executeInternal(ModerationCommand command) {
        MemberSnapshot member =
                memberQueryPort
                        .findByTelegramUserId(command.targetTelegramUserId())
                        .orElseThrow(
                                () ->
                                        new MemberNotFoundException(
                                                "Member not found for telegramUserId="
                                                        + command.targetTelegramUserId()));
        Instant now = clock.instant();

        return switch (command.action()) {
            case BAN -> applyBan(member, command, now);
            case UNBAN -> applyUnban(member, command, now);
            case WATCH -> applyWatch(member, command, now);
            case FALSE_POSITIVE -> applyFalsePositive(member, command, now);
        };
    }

    private DecisionResult applyBan(MemberSnapshot member, ModerationCommand command, Instant now) {
        // Check membership before acquiring active ban lock (FR-8 Step 2)
        Optional<MemberSnapshot> liveMember =
                memberQueryPort.checkAndSyncGroupMembership(
                        member.telegramUserId(), member.currentUsername());
        if (liveMember.isEmpty() || !liveMember.get().activeInGroup()) {
            return new DecisionResult(
                    false, false, false, "MEMBER_NOT_ACTIVE", "A'zo guruhda faol emas", null);
        }

        long groupId = monitoredGroupProvider.monitoredGroupId();
        if (groupId == 0L) {
            return new DecisionResult(
                    false, false, false, "GROUP_NOT_LINKED", "Kuzatiladigan guruh ulanmagan", null);
        }

        UUID decisionId = UuidV7.generate(clock);
        Instant unbanUntil = now.plus(Duration.ofHours(properties.detection().unbanWindowHours()));

        boolean acquiredBanLock =
                decisionRepository.tryInsertActiveBan(
                        decisionId,
                        member.id(),
                        command.adminAlertId(),
                        command.actorTelegramUserId(),
                        command.actorDisplayName(),
                        command.reason(),
                        unbanUntil,
                        now);
        if (!acquiredBanLock && isStaleBan(member.id(), now)) {
            // Lifted by hand while the bot missed the update: Telegram just confirmed that the
            // member is in the group.
            recordManualUnban(member.id(), now);
            decisionId = UuidV7.generate(clock);
            acquiredBanLock =
                    decisionRepository.tryInsertActiveBan(
                            decisionId,
                            member.id(),
                            command.adminAlertId(),
                            command.actorTelegramUserId(),
                            command.actorDisplayName(),
                            command.reason(),
                            unbanUntil,
                            now);
        }
        if (!acquiredBanLock) {
            return new DecisionResult(
                    false, true, false, "ALREADY_BANNED", "Allaqachon bajarilgan", null);
        }

        try {
            telegramModerationClient.banChatMember(groupId, member.telegramUserId());
        } catch (ModerationGatewayException ex) {
            // Undo the active-ban row (and the callback dedup mark) but still answer the admin.
            markRollbackOnly();
            meterRegistry.counter("moderation_failures_total", "decision", "BAN").increment();
            log.warn("Telegram BAN failed for memberId={}: {}", member.id(), ex.getMessage());
            return new DecisionResult(
                    false,
                    false,
                    false,
                    "TELEGRAM_ERROR",
                    "BAN bajarilmadi ("
                            + ex.getMessage()
                            + "). Bot guruhda \"Ban users\" huquqli admin ekanini tekshiring.",
                    null);
        }
        memberQueryPort.markMembershipStatus(member.id(), "KICKED");

        UUID effectiveAlertId =
                command.adminAlertId() != null
                        ? command.adminAlertId()
                        : alertUpdatePort.findOpenAlertIdForMember(member.id()).orElse(null);

        if (effectiveAlertId != null) {
            alertUpdatePort.markBannedAndEditMessage(
                    effectiveAlertId, command.actorDisplayName(), now, true);
        }
        alertUpdatePort.sendAdminNotice(
                "BAN bajarildi: ID "
                        + member.telegramUserId()
                        + " — "
                        + command.actorDisplayName());

        auditLogRepository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        command.actorTelegramUserId(),
                        command.actorDisplayName(),
                        command.actorRole(),
                        "BAN",
                        member.id(),
                        member.telegramUserId(),
                        Map.of("decisionId", decisionId.toString()),
                        MDC.get("traceId"),
                        now));
        meterRegistry.counter("moderation_decisions_total", "decision", "BAN").increment();

        return new DecisionResult(true, false, false, "BANNED", "BAN bajarildi", decisionId);
    }

    private DecisionResult applyUnban(
            MemberSnapshot member, ModerationCommand command, Instant now) {
        Optional<ActiveBanRecord> activeBanOpt = decisionRepository.findActiveBan(member.id());
        if (activeBanOpt.isEmpty()) {
            return new DecisionResult(false, true, false, "NOT_BANNED", "Faol ban topilmadi", null);
        }
        ActiveBanRecord activeBan = activeBanOpt.get();
        if (command.adminAlertId() != null
                && activeBan.unbanAvailableUntil() != null
                && now.isAfter(activeBan.unbanAvailableUntil())) {
            return new DecisionResult(
                    false,
                    false,
                    false,
                    "UNBAN_WINDOW_EXPIRED",
                    "24 soatlik unban muddati tugagan",
                    null);
        }

        long groupId = monitoredGroupProvider.monitoredGroupId();
        if (groupId == 0L) {
            return new DecisionResult(
                    false, false, false, "GROUP_NOT_LINKED", "Kuzatiladigan guruh ulanmagan", null);
        }

        UUID decisionId = UuidV7.generate(clock);
        try {
            telegramModerationClient.unbanChatMember(groupId, member.telegramUserId());
        } catch (ModerationGatewayException ex) {
            markRollbackOnly();
            meterRegistry.counter("moderation_failures_total", "decision", "UNBAN").increment();
            log.warn("Telegram UNBAN failed for memberId={}: {}", member.id(), ex.getMessage());
            return new DecisionResult(
                    false,
                    false,
                    false,
                    "TELEGRAM_ERROR",
                    "UNBAN bajarilmadi (" + ex.getMessage() + ")",
                    null);
        }
        decisionRepository.deactivateActiveBanAndRecordUnban(
                decisionId,
                member.id(),
                command.adminAlertId(),
                command.actorTelegramUserId(),
                command.actorDisplayName(),
                command.reason(),
                now);
        memberQueryPort.markMembershipStatus(member.id(), "LEFT");

        if (command.adminAlertId() != null) {
            alertUpdatePort.markUnbannedAndEditMessage(
                    command.adminAlertId(), command.actorDisplayName(), now);
        }
        auditLogRepository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        command.actorTelegramUserId(),
                        command.actorDisplayName(),
                        command.actorRole(),
                        "UNBAN",
                        member.id(),
                        member.telegramUserId(),
                        Map.of("decisionId", decisionId.toString()),
                        MDC.get("traceId"),
                        now));
        meterRegistry.counter("moderation_decisions_total", "decision", "UNBAN").increment();

        return new DecisionResult(true, false, false, "UNBANNED", "Bandan chiqarildi", decisionId);
    }

    private DecisionResult applyWatch(
            MemberSnapshot member, ModerationCommand command, Instant now) {
        UUID decisionId = UuidV7.generate(clock);
        decisionRepository.insertNonBanDecision(
                decisionId,
                member.id(),
                command.adminAlertId(),
                DecisionType.WATCH,
                command.actorTelegramUserId(),
                command.actorDisplayName(),
                command.reason(),
                now);
        Instant watchUntil = now.plus(Duration.ofDays(properties.detection().watchMuteDays()));
        if (command.adminAlertId() != null) {
            alertUpdatePort.markResolutionAndEditMessage(
                    command.adminAlertId(),
                    "WATCHING",
                    watchUntil,
                    "Kuzatishda qoldirildi (7 kun jim) — " + command.actorDisplayName());
        }
        auditLogRepository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        command.actorTelegramUserId(),
                        command.actorDisplayName(),
                        command.actorRole(),
                        "WATCH",
                        member.id(),
                        member.telegramUserId(),
                        Map.of("watchUntil", watchUntil.toString()),
                        MDC.get("traceId"),
                        now));
        meterRegistry.counter("moderation_decisions_total", "decision", "WATCH").increment();
        return new DecisionResult(
                true, false, false, "WATCHING", "Kuzatishda qoldirildi (7 kun)", decisionId);
    }

    private DecisionResult applyFalsePositive(
            MemberSnapshot member, ModerationCommand command, Instant now) {
        UUID decisionId = UuidV7.generate(clock);
        decisionRepository.insertNonBanDecision(
                decisionId,
                member.id(),
                command.adminAlertId(),
                DecisionType.FALSE_POSITIVE,
                command.actorTelegramUserId(),
                command.actorDisplayName(),
                command.reason(),
                now);
        whitelistRepository.upsertWhitelist(
                UuidV7.generate(clock),
                member.id(),
                command.actorDisplayName(),
                command.reason() != null ? command.reason() : "Admin marked FALSE_POSITIVE",
                now);
        if (command.adminAlertId() != null) {
            alertUpdatePort.markResolutionAndEditMessage(
                    command.adminAlertId(),
                    "FALSE_POSITIVE",
                    null,
                    "Xato deb belgilandi (oq ro'yxatda) — " + command.actorDisplayName());
        }
        auditLogRepository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        command.actorTelegramUserId(),
                        command.actorDisplayName(),
                        command.actorRole(),
                        "FALSE_POSITIVE",
                        member.id(),
                        member.telegramUserId(),
                        Map.of("whitelisted", true),
                        MDC.get("traceId"),
                        now));
        meterRegistry
                .counter("moderation_decisions_total", "decision", "FALSE_POSITIVE")
                .increment();
        return new DecisionResult(
                true, false, false, "FALSE_POSITIVE", "Oq ro'yxatga qo'shildi", decisionId);
    }

    @Override
    @Transactional
    public void handleMemberSeenOutsideBan(UUID memberId, Instant seenAt) {
        Optional<ActiveBanRecord> ban = decisionRepository.findActiveBan(memberId);
        // Updates that describe a moment before the ban (late messages) prove nothing.
        if (ban.isEmpty() || !seenAt.isAfter(ban.get().decidedAt())) {
            return;
        }
        recordManualUnban(memberId, clock.instant());
        alertUpdatePort
                .findBannedAlertIdForMember(memberId)
                .ifPresent(
                        alertId ->
                                alertUpdatePort.markUnbannedAndEditMessage(
                                        alertId, MANUAL_UNBAN_ACTOR, seenAt));
    }

    private boolean isStaleBan(UUID memberId, Instant now) {
        return decisionRepository
                .findActiveBan(memberId)
                .map(ban -> ban.decidedAt().plus(BAN_SETTLE_TIME).isBefore(now))
                .orElse(false);
    }

    private void recordManualUnban(UUID memberId, Instant now) {
        decisionRepository.deactivateActiveBanAndRecordUnban(
                UuidV7.generate(clock),
                memberId,
                null,
                null,
                MANUAL_UNBAN_ACTOR,
                "Ban Telegram'da qo'lda bekor qilingan",
                now);
        log.info("Ban of memberId={} was lifted by hand in Telegram", memberId);
    }

    private static void markRollbackOnly() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
    }

    private boolean isAuthorizedTelegramAdmin(long telegramUserId) {
        if (!settingsProvider.configuredAdminTelegramIds().contains(telegramUserId)) {
            return false;
        }
        return memberQueryPort.isLiveGroupAdmin(telegramUserId);
    }

    private static DecisionAction toDecisionAction(CallbackAction action) {
        return switch (action) {
            case BAN -> DecisionAction.BAN;
            case UNBAN -> DecisionAction.UNBAN;
            case WATCH -> DecisionAction.WATCH;
            case FALSE_POSITIVE -> DecisionAction.FALSE_POSITIVE;
        };
    }

    @Override
    @Transactional
    public boolean addToWhitelist(
            long telegramUserId, long actorTelegramId, String actorDisplayName, String reason) {
        Optional<MemberSnapshot> memberOpt = memberQueryPort.findByTelegramUserId(telegramUserId);
        if (memberOpt.isEmpty()) {
            return false;
        }
        MemberSnapshot member = memberOpt.get();
        Instant now = clock.instant();
        whitelistRepository.upsertWhitelist(
                UuidV7.generate(clock),
                member.id(),
                actorDisplayName,
                reason != null && !reason.isBlank() ? reason : "Admin Telegram whitelist command",
                now);
        auditLogRepository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        actorTelegramId,
                        actorDisplayName,
                        "ADMIN",
                        "WHITELIST_ADD",
                        member.id(),
                        telegramUserId,
                        Map.of("reason", reason != null ? reason : ""),
                        MDC.get("traceId"),
                        now));
        return true;
    }

    @Override
    @Transactional
    public boolean removeFromWhitelist(
            long telegramUserId, long actorTelegramId, String actorDisplayName) {
        Optional<MemberSnapshot> memberOpt = memberQueryPort.findByTelegramUserId(telegramUserId);
        if (memberOpt.isEmpty()) {
            return false;
        }
        MemberSnapshot member = memberOpt.get();
        Instant now = clock.instant();
        boolean removed = whitelistRepository.deactivateWhitelist(member.id(), now);
        if (removed) {
            auditLogRepository.append(
                    new NewAuditLog(
                            UuidV7.generate(clock),
                            actorTelegramId,
                            actorDisplayName,
                            "ADMIN",
                            "WHITELIST_REMOVE",
                            member.id(),
                            telegramUserId,
                            Map.of(),
                            MDC.get("traceId"),
                            now));
        }
        return removed;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isWhitelisted(UUID memberId) {
        return whitelistRepository.isWhitelisted(memberId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> findClearedAt(UUID memberId) {
        return whitelistRepository.findClearedAt(memberId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditLogEntry> listRecent(int limit) {
        return auditLogRepository.findRecent(Math.max(1, Math.min(limit, 200)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ModerationDecisionView> findDecisionsForMember(UUID memberId) {
        return decisionRepository.findDecisionsForMember(memberId);
    }
}
