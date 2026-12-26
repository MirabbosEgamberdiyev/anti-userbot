package uz.chustpop.antiuserbot.moderation.application.usecase;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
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
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.VerifiedCallback;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;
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

    private static final String ADMIN_NOT_CONFIRMED =
            "Telegram adminligingizni tasdiqlamadi, birozdan keyin qayta bosing";

    private static final Logger log = LoggerFactory.getLogger(ModerationService.class);
    private static final String MANUAL_UNBAN_ACTOR = "Telegram (qo'lda)";

    /** A younger ban may simply not have reached the membership data yet. */
    private static final Duration BAN_SETTLE_TIME = Duration.ofMinutes(5);

    /** Longer than a Telegram request can take; after it a claim counts as abandoned. */
    private static final Duration BAN_CLAIM_TIME = Duration.ofMinutes(2);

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
    private final TransactionTemplate transaction;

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
            Clock clock,
            PlatformTransactionManager transactionManager) {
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
        this.transaction = new TransactionTemplate(transactionManager);
        // Registered at 0 so dashboards and alerts see the series before the first decision.
        for (String decision : new String[] {"BAN", "UNBAN", "WATCH", "FALSE_POSITIVE"}) {
            meterRegistry.counter("moderation_decisions_total", "decision", decision);
        }
        for (String decision : new String[] {"BAN", "UNBAN"}) {
            meterRegistry.counter("moderation_failures_total", "decision", decision);
        }
    }

    /**
     * Not transactional: Telegram is asked and answered here, and a slow answer must not keep a
     * database connection. Each database step below is a transaction of its own.
     */
    @Override
    public void handleCallback(ModerationCallbackCommand command) {
        // Version '2' callbacks belong to admin setup flows (e.g. linking monitored group)
        if (command.callbackData() != null && command.callbackData().startsWith("2")) {
            return;
        }
        BooleanSupplier firstDelivery =
                () ->
                        updateDeduplicationPort.markUpdateIfNew(
                                command.updateId(), "CALLBACK_QUERY", command.receivedAt());
        Optional<VerifiedCallback> verifiedOpt = callbackTokens.verify(command.callbackData());
        if (verifiedOpt.isEmpty()) {
            log.warn(
                    "Rejected forged callback_data from telegramUserId={}",
                    command.fromTelegramUserId());
            boolean recorded =
                    auditOnce(
                            firstDelivery,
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
            if (!recorded) {
                return;
            }
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), "Noto'g'ri yoki soxta tugma!", true);
            return;
        }

        boolean authorized;
        try {
            authorized =
                    command.chatId() == properties.telegram().adminChatId()
                            && isAuthorizedTelegramAdmin(command.fromTelegramUserId());
        } catch (MembershipUnavailableException ex) {
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), ADMIN_NOT_CONFIRMED, true);
            return;
        }
        if (!authorized) {
            log.warn(
                    "Unauthorized moderation callback attempt by telegramUserId={} in chatId={}",
                    command.fromTelegramUserId(),
                    command.chatId());
            boolean recorded =
                    auditOnce(
                            firstDelivery,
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
            if (!recorded) {
                return;
            }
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
        // By creation, not delivery: an alert of the previous group may be sent after the switch.
        if (alert.createdAt() != null
                && monitoredGroupProvider
                        .linkedGroup()
                        .map(LinkedGroup::since)
                        .filter(alert.createdAt()::isBefore)
                        .isPresent()) {
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(),
                    "Bu ogohlantirish avval kuzatilgan guruhga tegishli",
                    true);
            return;
        }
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

        Optional<DecisionResult> outcome =
                executeInternal(
                        new ModerationCommand(
                                targetOpt.get().telegramUserId(),
                                alert.alertId(),
                                toDecisionAction(verified.action()),
                                command.fromTelegramUserId(),
                                actorDisplay,
                                "TELEGRAM_ADMIN",
                                "Telegram inline button",
                                false),
                        firstDelivery);

        outcome.ifPresent(
                result ->
                        telegramModerationClient.answerCallbackQuery(
                                command.callbackQueryId(),
                                result.message(),
                                result.alreadyCompleted()));
    }

    /** False for a redelivered update, which was audited and answered the first time. */
    private boolean auditOnce(BooleanSupplier firstDelivery, NewAuditLog entry) {
        return Boolean.TRUE.equals(
                transaction.execute(
                        tx -> {
                            if (!firstDelivery.getAsBoolean()) {
                                return false;
                            }
                            auditLogRepository.append(entry);
                            return true;
                        }));
    }

    @Override
    public DecisionResult execute(ModerationCommand command) {
        boolean authorized;
        try {
            authorized =
                    !command.verifyTelegramAdmin()
                            || (command.actorTelegramUserId() != null
                                    && isAuthorizedTelegramAdmin(command.actorTelegramUserId()));
        } catch (MembershipUnavailableException ex) {
            return new DecisionResult(
                    false, false, false, "TELEGRAM_ERROR", ADMIN_NOT_CONFIRMED, null);
        }
        if (!authorized) {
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
        if (command.adminAlertId() != null && !isAlertOfTarget(command)) {
            return new DecisionResult(
                    false, false, false, "ALERT_MISMATCH", "Bu alert boshqa a'zoga tegishli", null);
        }
        return executeInternal(command, () -> true).orElseThrow();
    }

    private boolean isAlertOfTarget(ModerationCommand command) {
        Optional<UUID> target =
                memberQueryPort
                        .findByTelegramUserId(command.targetTelegramUserId())
                        .map(MemberSnapshot::id);
        return target.isEmpty()
                || target.equals(
                        alertUpdatePort
                                .findById(command.adminAlertId())
                                .map(AlertTarget::memberId));
    }

    /** Empty when {@code firstDelivery} says this very update was already handled. */
    private Optional<DecisionResult> executeInternal(
            ModerationCommand command, BooleanSupplier firstDelivery) {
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
            case BAN -> applyBan(member, command, now, firstDelivery);
            case UNBAN -> applyUnban(member, command, now, firstDelivery);
            case WATCH ->
                    decideOnce(
                            firstDelivery,
                            () -> unlessBanned(member, () -> applyWatch(member, command, now)));
            case FALSE_POSITIVE ->
                    decideOnce(
                            firstDelivery,
                            () ->
                                    unlessBanned(
                                            member,
                                            () -> applyFalsePositive(member, command, now)));
        };
    }

    /** An old keyboard or page can still offer these; they would hide that the ban is in force. */
    private DecisionResult unlessBanned(MemberSnapshot member, Supplier<DecisionResult> decision) {
        boolean banned =
                decisionRepository
                        .findActiveBan(member.id())
                        .filter(ban -> !ban.abandoned(clock.instant()))
                        .isPresent();
        return banned
                ? new DecisionResult(
                        false,
                        true,
                        false,
                        "ALREADY_BANNED",
                        "A'zo ban qilingan. Avval bandan chiqaring",
                        null)
                : decision.get();
    }

    private Optional<DecisionResult> decideOnce(
            BooleanSupplier firstDelivery, Supplier<DecisionResult> decision) {
        return Optional.ofNullable(
                transaction.execute(tx -> firstDelivery.getAsBoolean() ? decision.get() : null));
    }

    private Optional<DecisionResult> applyBan(
            MemberSnapshot member,
            ModerationCommand command,
            Instant now,
            BooleanSupplier firstDelivery) {
        // An abandoned claim may already have removed the member from the group, so the membership
        // check would refuse to finish it.
        boolean finishingAbandonedBan =
                decisionRepository
                        .findActiveBan(member.id())
                        .map(ban -> ban.abandoned(now))
                        .orElse(false);
        // Check membership before acquiring active ban lock (FR-8 Step 2)
        boolean bannable;
        try {
            bannable = finishingAbandonedBan || isActiveInGroup(member);
        } catch (MembershipUnavailableException ex) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TELEGRAM_ERROR",
                            "Telegram a'zolikni tasdiqlamadi, birozdan keyin qayta bosing",
                            null));
        }
        if (!bannable) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "MEMBER_NOT_ACTIVE",
                            "A'zo guruhda faol emas",
                            null));
        }

        long groupId = monitoredGroupProvider.monitoredGroupId();
        if (groupId == 0L) {
            return Optional.of(groupNotLinked());
        }

        UUID decisionId = UuidV7.generate(clock);
        BanClaim claim =
                transaction.execute(
                        tx -> {
                            if (!firstDelivery.getAsBoolean()) {
                                return BanClaim.REDELIVERED;
                            }
                            return claimBan(decisionId, member.id(), command, now)
                                    ? BanClaim.ACQUIRED
                                    : BanClaim.HELD_BY_ANOTHER;
                        });
        if (claim == BanClaim.REDELIVERED) {
            return Optional.empty();
        }
        if (claim == BanClaim.HELD_BY_ANOTHER) {
            return Optional.of(alreadyBanned());
        }

        try {
            telegramModerationClient.banChatMember(groupId, member.telegramUserId());
        } catch (ModerationGatewayException ex) {
            if (ex.outcomeUnknown()) {
                // Telegram may have applied the ban: the claim stays, so that the next press can
                // finish it even if the member is already out of the group.
                decisionRepository.abandonBanClaim(decisionId, clock.instant());
            } else {
                decisionRepository.releaseBanClaim(decisionId);
            }
            meterRegistry.counter("moderation_failures_total", "decision", "BAN").increment();
            log.warn("Telegram BAN failed for memberId={}: {}", member.id(), ex.getMessage());
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TELEGRAM_ERROR",
                            ex.outcomeUnknown()
                                    ? "Telegram javobi kelmadi ("
                                            + ex.getMessage()
                                            + "). BAN ni qayta bosing."
                                    : "BAN bajarilmadi ("
                                            + ex.getMessage()
                                            + "). Bot guruhda \"Ban users\" huquqli admin"
                                            + " ekanini tekshiring.",
                            null));
        }
        return Optional.ofNullable(
                transaction.execute(tx -> recordBan(decisionId, member, command)));
    }

    private boolean isActiveInGroup(MemberSnapshot member) {
        return memberQueryPort
                .checkAndSyncGroupMembership(member.telegramUserId(), member.currentUsername())
                .map(MemberSnapshot::activeInGroup)
                .orElse(false);
    }

    private boolean claimBan(
            UUID decisionId, UUID memberId, ModerationCommand command, Instant now) {
        if (insertBanClaim(decisionId, memberId, command, now)) {
            return true;
        }
        Optional<ActiveBanRecord> current = decisionRepository.findActiveBan(memberId);
        if (current.isEmpty()) {
            return false;
        }
        ActiveBanRecord ban = current.get();
        if (ban.abandoned(now)) {
            decisionRepository.releaseBanClaim(ban.decisionId());
        } else if (!ban.pending() && ban.decidedAt().plus(BAN_SETTLE_TIME).isBefore(now)) {
            // Lifted by hand while the bot missed the update: Telegram just confirmed that the
            // member is in the group.
            recordManualUnban(memberId, now, now);
        } else {
            return false;
        }
        return insertBanClaim(decisionId, memberId, command, now);
    }

    private boolean insertBanClaim(
            UUID decisionId, UUID memberId, ModerationCommand command, Instant now) {
        return decisionRepository.tryClaimBan(
                decisionId,
                memberId,
                command.adminAlertId(),
                command.actorTelegramUserId(),
                command.actorDisplayName(),
                command.reason(),
                now.plus(Duration.ofHours(properties.detection().unbanWindowHours())),
                now,
                now.plus(BAN_CLAIM_TIME));
    }

    private DecisionResult recordBan(
            UUID decisionId, MemberSnapshot member, ModerationCommand command) {
        // The time Telegram confirmed it: whatever the member did before proves no manual unban.
        Instant now = clock.instant();
        if (!decisionRepository.confirmBan(decisionId, now)) {
            return alreadyBanned();
        }
        memberQueryPort.markMembershipStatus(member.id(), "KICKED");

        forDecidedAlerts(
                command,
                () -> alertUpdatePort.findAlertToBanForMember(member.id()),
                alertId ->
                        alertUpdatePort.markBannedAndEditMessage(
                                alertId, command.actorDisplayName(), now, true));
        alertUpdatePort.endWatches(member.id());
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

    private Optional<DecisionResult> applyUnban(
            MemberSnapshot member,
            ModerationCommand command,
            Instant now,
            BooleanSupplier firstDelivery) {
        Optional<ActiveBanRecord> activeBanOpt = decisionRepository.findActiveBan(member.id());
        if (activeBanOpt.isEmpty()) {
            return Optional.of(notBanned());
        }
        ActiveBanRecord activeBan = activeBanOpt.get();
        if (activeBan.pending() && !activeBan.abandoned(now)) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "BAN_IN_PROGRESS",
                            "BAN hali bajarilmoqda, birozdan keyin qayta bosing",
                            null));
        }
        if (command.adminAlertId() != null
                && activeBan.unbanAvailableUntil() != null
                && now.isAfter(activeBan.unbanAvailableUntil())) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "UNBAN_WINDOW_EXPIRED",
                            "24 soatlik unban muddati tugagan",
                            null));
        }

        long groupId = monitoredGroupProvider.monitoredGroupId();
        if (groupId == 0L) {
            return Optional.of(groupNotLinked());
        }

        if (!decisionRepository.tryClaimUnban(
                activeBan.decisionId(), now, now.plus(BAN_CLAIM_TIME))) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            true,
                            false,
                            "UNBAN_IN_PROGRESS",
                            "Bandan chiqarish allaqachon bajarilmoqda",
                            null));
        }
        try {
            telegramModerationClient.unbanChatMember(groupId, member.telegramUserId());
        } catch (ModerationGatewayException ex) {
            decisionRepository.releaseUnbanClaim(activeBan.decisionId());
            meterRegistry.counter("moderation_failures_total", "decision", "UNBAN").increment();
            log.warn("Telegram UNBAN failed for memberId={}: {}", member.id(), ex.getMessage());
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TELEGRAM_ERROR",
                            "UNBAN bajarilmadi (" + ex.getMessage() + ")",
                            null));
        }
        return decideOnce(firstDelivery, () -> recordUnban(member, command));
    }

    private DecisionResult recordUnban(MemberSnapshot member, ModerationCommand command) {
        Instant now = clock.instant();
        UUID decisionId = UuidV7.generate(clock);
        boolean lifted =
                decisionRepository.deactivateActiveBanAndRecordUnban(
                        decisionId,
                        member.id(),
                        command.adminAlertId(),
                        command.actorTelegramUserId(),
                        command.actorDisplayName(),
                        command.reason(),
                        now);
        if (!lifted) {
            return notBanned();
        }
        memberQueryPort.markMembershipStatus(member.id(), "LEFT");

        forDecidedAlerts(
                command,
                () -> alertUpdatePort.findBannedAlertIdForMember(member.id()),
                alertId ->
                        alertUpdatePort.markUnbannedAndEditMessage(
                                alertId, command.actorDisplayName(), now));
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
        forDecidedAlerts(
                command,
                () -> alertUpdatePort.findWatchableAlertIdForMember(member.id()),
                alertId ->
                        alertUpdatePort.markResolutionAndEditMessage(
                                alertId,
                                "WATCHING",
                                watchUntil,
                                "Kuzatishda qoldirildi (7 kun jim) — "
                                        + command.actorDisplayName()));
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

    /** The decision is about the member: nothing older may silence the member's next leak. */
    private void clearAlertsOf(UUID memberId, String actorDisplayName) {
        alertUpdatePort
                .findOpenAlertIdForMember(memberId)
                .ifPresent(alertId -> closeAsFalsePositive(alertId, actorDisplayName));
        alertUpdatePort.endWatches(memberId);
    }

    private void closeAsFalsePositive(UUID alertId, String actorDisplayName) {
        alertUpdatePort.markResolutionAndEditMessage(
                alertId,
                "FALSE_POSITIVE",
                null,
                "Xato deb belgilandi (oq ro'yxatda) — " + actorDisplayName);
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
            closeAsFalsePositive(command.adminAlertId(), command.actorDisplayName());
        }
        clearAlertsOf(member.id(), command.actorDisplayName());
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
        // Updates that describe a moment before the ban (late messages) prove nothing, and while
        // the bot is lifting the ban itself they are its own doing.
        if (ban.isPresent()
                && ban.get().abandoned(clock.instant())
                && seenAt.isAfter(ban.get().pendingUntil())) {
            // The unfinished ban never took effect.
            decisionRepository.releaseBanClaim(ban.get().decisionId());
            return;
        }
        if (ban.isEmpty()
                || ban.get().pending()
                || ban.get().beingLifted(clock.instant())
                || !seenAt.isAfter(ban.get().decidedAt())) {
            return;
        }
        recordManualUnban(memberId, seenAt, clock.instant());
    }

    @Override
    @Transactional
    public void handleWatchedGroupChanged(Instant changedAt) {
        decisionRepository.endAllActiveBans(changedAt);
    }

    private void recordManualUnban(UUID memberId, Instant seenAt, Instant now) {
        decisionRepository.deactivateActiveBanAndRecordUnban(
                UuidV7.generate(clock),
                memberId,
                null,
                null,
                MANUAL_UNBAN_ACTOR,
                "Ban Telegram'da qo'lda bekor qilingan",
                now);
        alertUpdatePort
                .findBannedAlertIdForMember(memberId)
                .ifPresent(
                        alertId ->
                                alertUpdatePort.markUnbannedAndEditMessage(
                                        alertId, MANUAL_UNBAN_ACTOR, seenAt));
        log.info("Ban of memberId={} was lifted by hand in Telegram", memberId);
    }

    /**
     * A decision is about the member. It is written on the alert whose button was pressed, if any,
     * and on the member's current one: that is the alert the next leak is compared with.
     */
    private static void forDecidedAlerts(
            ModerationCommand command,
            Supplier<Optional<UUID>> currentAlert,
            Consumer<UUID> update) {
        UUID pressed = command.adminAlertId();
        if (pressed != null) {
            update.accept(pressed);
        }
        currentAlert.get().filter(alertId -> !alertId.equals(pressed)).ifPresent(update);
    }

    private static DecisionResult alreadyBanned() {
        return new DecisionResult(
                false, true, false, "ALREADY_BANNED", "Allaqachon bajarilgan", null);
    }

    private static DecisionResult notBanned() {
        return new DecisionResult(false, true, false, "NOT_BANNED", "Faol ban topilmadi", null);
    }

    private static DecisionResult groupNotLinked() {
        return new DecisionResult(
                false, false, false, "GROUP_NOT_LINKED", "Kuzatiladigan guruh ulanmagan", null);
    }

    private enum BanClaim {
        ACQUIRED,
        HELD_BY_ANOTHER,
        REDELIVERED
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
        clearAlertsOf(member.id(), actorDisplayName);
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
