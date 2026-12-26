package uz.chustpop.antiuserbot.moderation.application.usecase;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort.AlertTarget;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository.NewAuditLog;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.WhitelistRepository;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;
import uz.chustpop.antiuserbot.moderation.domain.MemberNotFoundException;
import uz.chustpop.antiuserbot.moderation.domain.NotAuthorizedAdminException;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Coordinates admin moderation decisions (WATCH, FALSE_POSITIVE, and delegates BAN/UNBAN to {@link
 * BanExecutionService}).
 */
@Service
public class ModerationService implements ExecuteModerationDecisionUseCase {

    static final String ADMIN_NOT_CONFIRMED =
            "Telegram adminligingizni tasdiqlamadi, birozdan keyin qayta bosing";

    private final AlertUpdatePort alertUpdatePort;
    private final MemberQueryPort memberQueryPort;
    private final DetectionSettingsProvider settingsProvider;
    private final ModerationDecisionRepository decisionRepository;
    private final WhitelistRepository whitelistRepository;
    private final AdminAuditLogRepository auditLogRepository;
    private final BanExecutionService banExecutionService;
    private final WhitelistManagementService whitelistManagementService;
    private final AntiUserbotProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public ModerationService(
            AlertUpdatePort alertUpdatePort,
            MemberQueryPort memberQueryPort,
            DetectionSettingsProvider settingsProvider,
            ModerationDecisionRepository decisionRepository,
            WhitelistRepository whitelistRepository,
            AdminAuditLogRepository auditLogRepository,
            BanExecutionService banExecutionService,
            WhitelistManagementService whitelistManagementService,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.alertUpdatePort = alertUpdatePort;
        this.memberQueryPort = memberQueryPort;
        this.settingsProvider = settingsProvider;
        this.decisionRepository = decisionRepository;
        this.whitelistRepository = whitelistRepository;
        this.auditLogRepository = auditLogRepository;
        this.banExecutionService = banExecutionService;
        this.whitelistManagementService = whitelistManagementService;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        for (String decision : new String[] {"WATCH", "FALSE_POSITIVE"}) {
            meterRegistry.counter("moderation_decisions_total", "decision", decision);
        }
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
        return executeForUpdate(command, () -> true).orElseThrow();
    }

    /** Empty when {@code firstDelivery} says this very update was already handled. */
    Optional<DecisionResult> executeForUpdate(
            ModerationCommand command, BooleanSupplier firstDelivery) {
        Optional<MemberSnapshot> found =
                command.monitoredChatId() != null
                        ? memberQueryPort.findByChatAndTelegramUserId(
                                command.monitoredChatId(), command.targetTelegramUserId())
                        : memberQueryPort.findByTelegramUserId(command.targetTelegramUserId());
        MemberSnapshot member =
                found.orElseThrow(
                        () ->
                                new MemberNotFoundException(
                                        "Member not found for telegramUserId="
                                                + command.targetTelegramUserId()));
        Instant now = clock.instant();

        return switch (command.action()) {
            case BAN -> banExecutionService.applyBan(member, command, now, firstDelivery);
            case UNBAN -> banExecutionService.applyUnban(member, command, now, firstDelivery);
            case MUTE -> banExecutionService.applyMute(member, command, now, firstDelivery);
            case UNMUTE -> banExecutionService.applyUnmute(member, command, now, firstDelivery);
            case KICK -> banExecutionService.applyKick(member, command, now, firstDelivery);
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

    boolean isAuthorizedTelegramAdmin(long telegramUserId) {
        if (!settingsProvider.configuredAdminTelegramIds().contains(telegramUserId)) {
            return false;
        }
        return memberQueryPort.isLiveGroupAdmin(telegramUserId);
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

    private DecisionResult unlessBanned(MemberSnapshot member, Supplier<DecisionResult> decision) {
        return banExecutionService.hasActiveBan(member.id())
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
        BanExecutionService.forDecidedAlerts(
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
            whitelistManagementService.closeAsFalsePositive(
                    command.adminAlertId(), command.actorDisplayName());
        }
        whitelistManagementService.clearAlertsOf(member.id(), command.actorDisplayName());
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
}
