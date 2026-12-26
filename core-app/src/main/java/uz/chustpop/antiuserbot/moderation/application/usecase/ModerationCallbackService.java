package uz.chustpop.antiuserbot.moderation.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort.AlertTarget;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.HandleModerationCallbackUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository.NewAuditLog;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.VerifiedCallback;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Verifies signed Telegram alert inline-button callbacks, checks live admin rights, alert binding,
 * and action TTL, then delegates execution to {@link ModerationService}.
 */
@Service
public class ModerationCallbackService implements HandleModerationCallbackUseCase {

    private static final Logger log = LoggerFactory.getLogger(ModerationCallbackService.class);

    private final UpdateDeduplicationPort updateDeduplicationPort;
    private final CallbackTokenService callbackTokens;
    private final AlertUpdatePort alertUpdatePort;
    private final MemberQueryPort memberQueryPort;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final AdminAuditLogRepository auditLogRepository;
    private final TelegramModerationClient telegramModerationClient;
    private final AntiUserbotProperties properties;
    private final ModerationService moderationService;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public ModerationCallbackService(
            UpdateDeduplicationPort updateDeduplicationPort,
            CallbackTokenService callbackTokens,
            AlertUpdatePort alertUpdatePort,
            MemberQueryPort memberQueryPort,
            MonitoredGroupProvider monitoredGroupProvider,
            AdminAuditLogRepository auditLogRepository,
            TelegramModerationClient telegramModerationClient,
            AntiUserbotProperties properties,
            ModerationService moderationService,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.updateDeduplicationPort = updateDeduplicationPort;
        this.callbackTokens = callbackTokens;
        this.alertUpdatePort = alertUpdatePort;
        this.memberQueryPort = memberQueryPort;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.auditLogRepository = auditLogRepository;
        this.telegramModerationClient = telegramModerationClient;
        this.properties = properties;
        this.moderationService = moderationService;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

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
                            && moderationService.isAuthorizedTelegramAdmin(
                                    command.fromTelegramUserId());
        } catch (MembershipUnavailableException ex) {
            telegramModerationClient.answerCallbackQuery(
                    command.callbackQueryId(), ModerationService.ADMIN_NOT_CONFIRMED, true);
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
                moderationService.executeForUpdate(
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

    private static DecisionAction toDecisionAction(CallbackAction action) {
        return switch (action) {
            case BAN -> DecisionAction.BAN;
            case UNBAN -> DecisionAction.UNBAN;
            case WATCH -> DecisionAction.WATCH;
            case FALSE_POSITIVE -> DecisionAction.FALSE_POSITIVE;
        };
    }
}
