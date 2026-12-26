package uz.chustpop.antiuserbot.moderation.application.usecase;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ReconcileManualUnbanUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository.NewAuditLog;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository.ActiveBanRecord;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient.ModerationGatewayException;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Executes idempotent two-phase BAN and UNBAN decisions against Telegram outside database
 * transactions and reconciles bans lifted manually inside Telegram.
 */
@Service
public class BanExecutionService implements ReconcileManualUnbanUseCase {

    private static final Logger log = LoggerFactory.getLogger(BanExecutionService.class);
    private static final String MANUAL_UNBAN_ACTOR = "Telegram (qo'lda)";

    /** A younger ban may simply not have reached the membership data yet. */
    private static final Duration BAN_SETTLE_TIME = Duration.ofMinutes(5);

    /** Longer than a Telegram request can take; after it a claim counts as abandoned. */
    private static final Duration BAN_CLAIM_TIME = Duration.ofMinutes(2);

    private final AlertUpdatePort alertUpdatePort;
    private final MemberQueryPort memberQueryPort;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final DetectionSettingsProvider settingsProvider;
    private final ModerationDecisionRepository decisionRepository;
    private final AdminAuditLogRepository auditLogRepository;
    private final TelegramModerationClient telegramModerationClient;
    private final AntiUserbotProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public BanExecutionService(
            AlertUpdatePort alertUpdatePort,
            MemberQueryPort memberQueryPort,
            MonitoredGroupProvider monitoredGroupProvider,
            DetectionSettingsProvider settingsProvider,
            ModerationDecisionRepository decisionRepository,
            AdminAuditLogRepository auditLogRepository,
            TelegramModerationClient telegramModerationClient,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.alertUpdatePort = alertUpdatePort;
        this.memberQueryPort = memberQueryPort;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.settingsProvider = settingsProvider;
        this.decisionRepository = decisionRepository;
        this.auditLogRepository = auditLogRepository;
        this.telegramModerationClient = telegramModerationClient;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        for (String decision : new String[] {"BAN", "UNBAN", "MUTE", "UNMUTE", "KICK"}) {
            meterRegistry.counter("moderation_decisions_total", "decision", decision);
            meterRegistry.counter("moderation_failures_total", "decision", decision);
        }
    }

    boolean hasActiveBan(UUID memberId) {
        return decisionRepository
                .findActiveBan(memberId)
                .filter(ban -> !ban.abandoned(clock.instant()))
                .isPresent();
    }

    Optional<DecisionResult> applyBan(
            MemberSnapshot member,
            ModerationCommand command,
            Instant now,
            BooleanSupplier firstDelivery) {
        long groupId = resolveGroupId(command, member);
        if (groupId == 0L) {
            return Optional.of(groupNotLinked());
        }
        Optional<DecisionResult> protectedRefusal =
                refuseIfProtectedTarget(command, groupId, member);
        if (protectedRefusal.isPresent()) {
            return protectedRefusal;
        }

        boolean finishingAbandonedBan =
                decisionRepository
                        .findActiveBan(member.id())
                        .map(ban -> ban.abandoned(now))
                        .orElse(false);
        boolean bannable;
        try {
            bannable = finishingAbandonedBan || isActiveInGroup(command, member, groupId);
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

        Instant untilDate =
                command.durationHours() != null && command.durationHours() > 0
                        ? now.plus(Duration.ofHours(command.durationHours()))
                        : null;
        try {
            if (untilDate != null) {
                telegramModerationClient.banChatMember(groupId, member.telegramUserId(), untilDate);
            } else {
                telegramModerationClient.banChatMember(groupId, member.telegramUserId());
            }
        } catch (ModerationGatewayException ex) {
            if (ex.outcomeUnknown()) {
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

    Optional<DecisionResult> applyUnban(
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

        long groupId = resolveGroupId(command, member);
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
        return Optional.ofNullable(
                transaction.execute(
                        tx -> firstDelivery.getAsBoolean() ? recordUnban(member, command) : null));
    }

    @Override
    @Transactional
    public void handleMemberSeenOutsideBan(UUID memberId, Instant seenAt) {
        Optional<ActiveBanRecord> ban = decisionRepository.findActiveBan(memberId);
        if (ban.isPresent()
                && ban.get().abandoned(clock.instant())
                && seenAt.isAfter(ban.get().pendingUntil())) {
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

    Optional<DecisionResult> applyMute(
            MemberSnapshot member,
            ModerationCommand command,
            Instant now,
            BooleanSupplier firstDelivery) {
        long groupId = resolveGroupId(command, member);
        if (groupId == 0L) {
            return Optional.of(groupNotLinked());
        }
        Optional<DecisionResult> protectedRefusal =
                refuseIfProtectedTarget(command, groupId, member);
        if (protectedRefusal.isPresent()) {
            return protectedRefusal;
        }
        Instant untilDate =
                command.durationHours() != null && command.durationHours() > 0
                        ? now.plus(Duration.ofHours(command.durationHours()))
                        : null;
        try {
            telegramModerationClient.restrictChatMember(
                    groupId, member.telegramUserId(), false, untilDate);
        } catch (ModerationGatewayException ex) {
            meterRegistry.counter("moderation_failures_total", "decision", "MUTE").increment();
            log.warn("Telegram MUTE failed for memberId={}: {}", member.id(), ex.getMessage());
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TELEGRAM_ERROR",
                            "MUTE bajarilmadi (" + ex.getMessage() + ")",
                            null));
        }
        return Optional.ofNullable(
                transaction.execute(
                        tx -> {
                            if (!firstDelivery.getAsBoolean()) {
                                return null;
                            }
                            Instant ts = clock.instant();
                            UUID decisionId = UuidV7.generate(clock);
                            decisionRepository.insertNonBanDecision(
                                    decisionId,
                                    member.id(),
                                    command.adminAlertId(),
                                    DecisionType.MUTE,
                                    command.durationHours(),
                                    command.actorTelegramUserId(),
                                    command.actorDisplayName(),
                                    command.reason(),
                                    ts);
                            memberQueryPort.markMutedStatus(member.id(), "RESTRICTED", untilDate);
                            auditLogRepository.append(
                                    new NewAuditLog(
                                            UuidV7.generate(clock),
                                            command.actorTelegramUserId(),
                                            command.actorDisplayName(),
                                            command.actorRole(),
                                            "MUTE",
                                            member.id(),
                                            member.telegramUserId(),
                                            Map.of(
                                                    "decisionId",
                                                    decisionId.toString(),
                                                    "durationHours",
                                                    command.durationHours() != null
                                                            ? command.durationHours()
                                                            : 0),
                                            MDC.get("traceId"),
                                            ts));
                            meterRegistry
                                    .counter("moderation_decisions_total", "decision", "MUTE")
                                    .increment();
                            return new DecisionResult(
                                    true,
                                    false,
                                    false,
                                    "MUTED",
                                    "A'zo cheklandi (MUTE)",
                                    decisionId);
                        }));
    }

    Optional<DecisionResult> applyUnmute(
            MemberSnapshot member,
            ModerationCommand command,
            Instant now,
            BooleanSupplier firstDelivery) {
        long groupId = resolveGroupId(command, member);
        if (groupId == 0L) {
            return Optional.of(groupNotLinked());
        }
        try {
            telegramModerationClient.restrictChatMember(
                    groupId, member.telegramUserId(), true, null);
        } catch (ModerationGatewayException ex) {
            meterRegistry.counter("moderation_failures_total", "decision", "UNMUTE").increment();
            log.warn("Telegram UNMUTE failed for memberId={}: {}", member.id(), ex.getMessage());
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TELEGRAM_ERROR",
                            "UNMUTE bajarilmadi (" + ex.getMessage() + ")",
                            null));
        }
        return Optional.ofNullable(
                transaction.execute(
                        tx -> {
                            if (!firstDelivery.getAsBoolean()) {
                                return null;
                            }
                            Instant ts = clock.instant();
                            UUID decisionId = UuidV7.generate(clock);
                            decisionRepository.insertNonBanDecision(
                                    decisionId,
                                    member.id(),
                                    command.adminAlertId(),
                                    DecisionType.UNMUTE,
                                    null,
                                    command.actorTelegramUserId(),
                                    command.actorDisplayName(),
                                    command.reason(),
                                    ts);
                            memberQueryPort.markMutedStatus(member.id(), "MEMBER", null);
                            auditLogRepository.append(
                                    new NewAuditLog(
                                            UuidV7.generate(clock),
                                            command.actorTelegramUserId(),
                                            command.actorDisplayName(),
                                            command.actorRole(),
                                            "UNMUTE",
                                            member.id(),
                                            member.telegramUserId(),
                                            Map.of("decisionId", decisionId.toString()),
                                            MDC.get("traceId"),
                                            ts));
                            meterRegistry
                                    .counter("moderation_decisions_total", "decision", "UNMUTE")
                                    .increment();
                            return new DecisionResult(
                                    true,
                                    false,
                                    false,
                                    "UNMUTED",
                                    "Cheklov olib tashlandi (UNMUTE)",
                                    decisionId);
                        }));
    }

    Optional<DecisionResult> applyKick(
            MemberSnapshot member,
            ModerationCommand command,
            Instant now,
            BooleanSupplier firstDelivery) {
        long groupId = resolveGroupId(command, member);
        if (groupId == 0L) {
            return Optional.of(groupNotLinked());
        }
        Optional<DecisionResult> protectedRefusal =
                refuseIfProtectedTarget(command, groupId, member);
        if (protectedRefusal.isPresent()) {
            return protectedRefusal;
        }
        try {
            telegramModerationClient.banChatMember(groupId, member.telegramUserId(), null);
            telegramModerationClient.unbanChatMember(groupId, member.telegramUserId());
        } catch (ModerationGatewayException ex) {
            meterRegistry.counter("moderation_failures_total", "decision", "KICK").increment();
            log.warn("Telegram KICK failed for memberId={}: {}", member.id(), ex.getMessage());
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TELEGRAM_ERROR",
                            "KICK bajarilmadi (" + ex.getMessage() + ")",
                            null));
        }
        return Optional.ofNullable(
                transaction.execute(
                        tx -> {
                            if (!firstDelivery.getAsBoolean()) {
                                return null;
                            }
                            Instant ts = clock.instant();
                            UUID decisionId = UuidV7.generate(clock);
                            decisionRepository.insertNonBanDecision(
                                    decisionId,
                                    member.id(),
                                    command.adminAlertId(),
                                    DecisionType.KICK,
                                    null,
                                    command.actorTelegramUserId(),
                                    command.actorDisplayName(),
                                    command.reason(),
                                    ts);
                            memberQueryPort.markMutedStatus(member.id(), "LEFT", null);
                            auditLogRepository.append(
                                    new NewAuditLog(
                                            UuidV7.generate(clock),
                                            command.actorTelegramUserId(),
                                            command.actorDisplayName(),
                                            command.actorRole(),
                                            "KICK",
                                            member.id(),
                                            member.telegramUserId(),
                                            Map.of("decisionId", decisionId.toString()),
                                            MDC.get("traceId"),
                                            ts));
                            meterRegistry
                                    .counter("moderation_decisions_total", "decision", "KICK")
                                    .increment();
                            return new DecisionResult(
                                    true,
                                    false,
                                    false,
                                    "KICKED",
                                    "A'zo guruhdan chiqarildi (KICK)",
                                    decisionId);
                        }));
    }

    private long resolveGroupId(ModerationCommand command, MemberSnapshot member) {
        UUID chatId =
                command.monitoredChatId() != null
                        ? command.monitoredChatId()
                        : member.monitoredChatId();
        if (chatId != null) {
            Optional<Long> resolved = monitoredGroupProvider.findTelegramChatId(chatId);
            if (resolved.isPresent()) {
                return resolved.get();
            }
        }
        return monitoredGroupProvider.monitoredGroupId();
    }

    private Optional<DecisionResult> refuseIfProtectedTarget(
            ModerationCommand command, long groupId, MemberSnapshot member) {
        if (settingsProvider.configuredOwnerTelegramIds().contains(member.telegramUserId())) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TARGET_PROTECTED",
                            "Platforma egasiga (OWNER) jazo qo'llab bo'lmaydi",
                            null));
        }
        if (member.groupAdmin()) {
            return Optional.of(
                    new DecisionResult(
                            false,
                            false,
                            false,
                            "TARGET_PROTECTED",
                            "Guruh admini yoki egasiga BAN/MUTE/KICK qo'llab bo'lmaydi",
                            null));
        }
        try {
            if (memberQueryPort.isLiveGroupAdmin(groupId, member.telegramUserId())) {
                return Optional.of(
                        new DecisionResult(
                                false,
                                false,
                                false,
                                "TARGET_PROTECTED",
                                "Guruh admini yoki egasiga BAN/MUTE/KICK qo'llab bo'lmaydi",
                                null));
            }
        } catch (MembershipUnavailableException ignored) {
            // Fall through; Telegram Bot API still enforces group admin protections.
        }
        return Optional.empty();
    }

    private boolean isActiveInGroup(
            ModerationCommand command, MemberSnapshot member, long groupId) {
        UUID chatId =
                command.monitoredChatId() != null
                        ? command.monitoredChatId()
                        : member.monitoredChatId();
        return memberQueryPort
                .checkAndSyncGroupMembership(
                        chatId, groupId, member.telegramUserId(), member.currentUsername())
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

    static void forDecidedAlerts(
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
}
