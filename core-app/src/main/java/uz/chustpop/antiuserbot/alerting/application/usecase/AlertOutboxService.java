package uz.chustpop.antiuserbot.alerting.application.usecase;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository.StoredAlert;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository.OutboxTask;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.EditMessageCommand;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.InlineButton;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.SendMessageCommand;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.TelegramSendResult;
import uz.chustpop.antiuserbot.alerting.domain.AdminPanelLink;
import uz.chustpop.antiuserbot.alerting.domain.TelegramTextLimits;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

@Service
public class AlertOutboxService {

    private static final Logger log = LoggerFactory.getLogger(AlertOutboxService.class);
    private static final int MAX_ATTEMPTS = 20;
    private static final Duration REJECTED_RETRY_DELAY = Duration.ofMinutes(5);

    private final OutboxTaskRepository outboxRepository;
    private final AdminAlertRepository alertRepository;
    private final MemberQueryPort memberQueryPort;
    private final TelegramMessagingClient messagingClient;
    private final CallbackTokenService callbackTokens;
    private final AntiUserbotProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;
    private final AtomicLong lastSendEpochMs = new AtomicLong(0L);

    public AlertOutboxService(
            OutboxTaskRepository outboxRepository,
            AdminAlertRepository alertRepository,
            MemberQueryPort memberQueryPort,
            TelegramMessagingClient messagingClient,
            CallbackTokenService callbackTokens,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry,
            Clock clock) {
        this.outboxRepository = outboxRepository;
        this.alertRepository = alertRepository;
        this.memberQueryPort = memberQueryPort;
        this.messagingClient = messagingClient;
        this.callbackTokens = callbackTokens;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        // Registered at 0 so dashboards and alerts see the series before the first event.
        for (String level : new String[] {"MEDIUM", "HIGH", "CRITICAL"}) {
            meterRegistry.counter("alerts_sent_total", "level", level);
        }
        for (String type : new String[] {"DISPATCH_ALERT", "EDIT_RESOLVED_ALERT", "SEND_NOTICE"}) {
            meterRegistry.counter("outbox_tasks_failed_total", "type", type);
        }
    }

    public void processPendingBatch() {
        Instant now = clock.instant();
        Instant leaseExpiredBefore =
                now.minus(Duration.ofMinutes(properties.ops().outboxLeaseMinutes()));
        List<OutboxTask> tasks = outboxRepository.claimPendingBatch(now, leaseExpiredBefore, 20);
        for (OutboxTask task : tasks) {
            processSingleTask(task);
        }
    }

    private void processSingleTask(OutboxTask task) {
        Instant now = clock.instant();
        try {
            respectRateLimit();
            TelegramSendResult result = executeTask(task);
            handleResult(task, result, now);
        } catch (Exception ex) {
            log.error(
                    "Unexpected error processing outbox taskId={}: {}",
                    task.id(),
                    LogSanitizer.describe(ex),
                    ex);
            scheduleRetryOrFail(task, "Unexpected error: " + LogSanitizer.describe(ex), now);
        }
    }

    private TelegramSendResult executeTask(OutboxTask task) {
        return switch (task.taskType()) {
            case "DISPATCH_ALERT" -> dispatchAlert(task.aggregateId());
            case "EDIT_RESOLVED_ALERT" -> editResolvedAlert(task.aggregateId());
            case "SEND_NOTICE" -> sendNotice(task);
            default ->
                    new TelegramSendResult.PermanentFailure(
                            400, "Unknown taskType: " + task.taskType());
        };
    }

    private TelegramSendResult dispatchAlert(UUID alertId) {
        Optional<StoredAlert> alertOpt = alertRepository.findById(alertId);
        if (alertOpt.isEmpty()) {
            return new TelegramSendResult.NotModified();
        }
        StoredAlert alert = alertOpt.get();
        Optional<MemberSnapshot> memberOpt = memberQueryPort.findById(alert.memberId());
        long telegramUserId = memberOpt.map(MemberSnapshot::telegramUserId).orElse(0L);
        List<List<InlineButton>> keyboard = keyboardFor(alert, telegramUserId);

        if (alert.telegramMessageId() == null || !isInCurrentAdminChat(alert)) {
            return sendNewAlertMessage(alert, keyboard);
        }
        TelegramSendResult editRes = editAlertMessage(alert, keyboard);
        if (isButtonUrlRejected(editRes)) {
            editRes = editAlertMessage(alert, withoutLinks(keyboard));
        }
        if (editRes instanceof TelegramSendResult.Sent
                || editRes instanceof TelegramSendResult.NotModified) {
            alertRepository.markSent(
                    alertId, alert.adminChatId(), alert.telegramMessageId(), clock.instant());
            meterRegistry.counter("alerts_sent_total", "level", alert.riskLevel()).increment();
        }
        if (isMessageLost(editRes)) {
            log.warn("Telegram message of alertId={} is gone; sending the alert again", alertId);
            return sendNewAlertMessage(alert, keyboard);
        }
        return editRes;
    }

    private TelegramSendResult editAlertMessage(
            StoredAlert alert, List<List<InlineButton>> keyboard) {
        return messagingClient.editMessageText(
                new EditMessageCommand(
                        alert.adminChatId(),
                        alert.telegramMessageId(),
                        alert.renderedText(),
                        keyboard));
    }

    private TelegramSendResult sendNewAlertMessage(
            StoredAlert alert, List<List<InlineButton>> keyboard) {
        // The configured chat, not the stored one: an operator may have corrected it meanwhile.
        long chatId = properties.telegram().adminChatId();
        TelegramSendResult res =
                messagingClient.sendMessage(
                        new SendMessageCommand(chatId, alert.renderedText(), keyboard));
        if (isButtonUrlRejected(res)) {
            log.warn("Telegram rejected the admin panel URL button; resending without it");
            res =
                    messagingClient.sendMessage(
                            new SendMessageCommand(
                                    chatId, alert.renderedText(), withoutLinks(keyboard)));
        }
        if (res instanceof TelegramSendResult.Sent sent) {
            alertRepository.markSent(alert.id(), chatId, sent.messageId(), clock.instant());
            meterRegistry.counter("alerts_sent_total", "level", alert.riskLevel()).increment();
        }
        return res;
    }

    private TelegramSendResult editResolvedAlert(UUID alertId) {
        Optional<StoredAlert> alertOpt = alertRepository.findById(alertId);
        if (alertOpt.isEmpty()
                || alertOpt.get().telegramMessageId() == null
                || !isInCurrentAdminChat(alertOpt.get())) {
            return new TelegramSendResult.NotModified();
        }
        StoredAlert alert = alertOpt.get();
        if ("OPEN".equals(alert.resolutionStatus())) {
            // Reopened while this edit was waiting: the newer dispatch shows the current state.
            return new TelegramSendResult.NotModified();
        }
        TelegramSendResult editRes = editAlertMessage(alert, resolvedKeyboard(alert));
        // The decision is already made and answered; there is no message left to update.
        return isMessageLost(editRes) ? new TelegramSendResult.NotModified() : editRes;
    }

    /**
     * Plain notice. Long texts are split into several messages (Telegram limit 4096 chars); an
     * optional inline keyboard ({@code buttons}: rows of {text, callbackData|url}) is attached to
     * the last part.
     */
    private TelegramSendResult sendNotice(OutboxTask task) {
        long requestedChatId = ((Number) task.payload().get("chatId")).longValue();
        long chatId =
                Boolean.TRUE.equals(task.payload().get("mustDeliver"))
                        ? properties.telegram().adminChatId()
                        : requestedChatId;
        String text = String.valueOf(task.payload().get("text"));
        List<List<InlineButton>> keyboard = parseButtons(task.payload().get("buttons"));
        List<String> parts = TelegramTextLimits.chunks(text);
        // A retry after a partial failure continues with the first undelivered part instead of
        // sending the earlier parts again.
        Object sentRaw = task.payload().get("sentParts");
        int alreadySent = sentRaw instanceof Number n ? n.intValue() : 0;
        Long replyTo =
                chatId == requestedChatId
                                && task.payload().get("replyToMessageId") instanceof Number n
                        ? n.longValue()
                        : null;
        TelegramSendResult last = new TelegramSendResult.NotModified();
        for (int i = alreadySent; i < parts.size(); i++) {
            boolean isLast = i == parts.size() - 1;
            last =
                    messagingClient.sendMessage(
                            new SendMessageCommand(
                                    chatId,
                                    parts.get(i),
                                    isLast ? keyboard : List.of(),
                                    replyTo));
            if (!(last instanceof TelegramSendResult.Sent)) {
                return last;
            }
            if (!isLast) {
                outboxRepository.recordSentParts(task.id(), i + 1, clock.instant());
                respectRateLimit();
            }
        }
        return last;
    }

    @SuppressWarnings("unchecked")
    private static List<List<InlineButton>> parseButtons(Object raw) {
        if (!(raw instanceof List<?> rows)) {
            return List.of();
        }
        List<List<InlineButton>> keyboard = new ArrayList<>();
        for (Object rowObj : rows) {
            if (!(rowObj instanceof List<?> row)) {
                continue;
            }
            List<InlineButton> buttons = new ArrayList<>();
            for (Object buttonObj : row) {
                if (buttonObj instanceof Map<?, ?> b && b.get("text") != null) {
                    Object cb = b.get("callbackData");
                    Object url = b.get("url");
                    if (cb != null) {
                        buttons.add(InlineButton.callback(b.get("text").toString(), cb.toString()));
                    } else if (url != null && AdminPanelLink.isPublicHttps(url.toString())) {
                        buttons.add(InlineButton.link(b.get("text").toString(), url.toString()));
                    }
                }
            }
            if (!buttons.isEmpty()) {
                keyboard.add(buttons);
            }
        }
        return keyboard;
    }

    /** The message was deleted or belongs to another bot, so it can never be edited. */
    private static boolean isMessageLost(TelegramSendResult result) {
        return result instanceof TelegramSendResult.PermanentFailure pf
                && pf.statusCode() == 400
                && containsAny(
                        pf.reason(),
                        "message to edit not found",
                        "message_id_invalid",
                        "message can't be edited");
    }

    /**
     * The token was revoked, the bot was removed from the admin chat or the chat id is wrong: all
     * are fixed by an operator, after which the same request succeeds.
     */
    private static boolean isFixableByOperator(TelegramSendResult.PermanentFailure failure) {
        return switch (failure.statusCode()) {
            case 401, 403, 404 -> true;
            case 400 ->
                    containsAny(
                            failure.reason(),
                            "chat not found",
                            "upgraded to a supergroup",
                            "not enough rights",
                            "no rights to send",
                            "chat_write_forbidden");
            default -> false;
        };
    }

    /** Ordinary notices (command answers, digests) are pointless after a long delay. */
    private static boolean mustDeliver(OutboxTask task) {
        return !"SEND_NOTICE".equals(task.taskType())
                || Boolean.TRUE.equals(task.payload().get("mustDeliver"));
    }

    private static boolean containsAny(String text, String... fragments) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        return java.util.Arrays.stream(fragments).anyMatch(lower::contains);
    }

    private static boolean isButtonUrlRejected(TelegramSendResult result) {
        return result instanceof TelegramSendResult.PermanentFailure pf
                && pf.statusCode() == 400
                && pf.reason() != null
                && pf.reason().toLowerCase(java.util.Locale.ROOT).contains("url");
    }

    private static List<List<InlineButton>> withoutLinks(List<List<InlineButton>> keyboard) {
        return keyboard.stream()
                .map(row -> row.stream().filter(b -> b.url() == null).toList())
                .filter(row -> !row.isEmpty())
                .toList();
    }

    private void handleResult(OutboxTask task, TelegramSendResult result, Instant now) {
        switch (result) {
            case TelegramSendResult.Sent ignored -> outboxRepository.markCompleted(task.id(), now);
            case TelegramSendResult.NotModified ignored ->
                    outboxRepository.markCompleted(task.id(), now);
            case TelegramSendResult.RateLimited rl -> {
                Instant retryAt = now.plusSeconds(Math.max(1, rl.retryAfterSeconds()));
                log.warn(
                        "Telegram 429 rate limit on taskId={}, retryAfter={}s",
                        task.id(),
                        rl.retryAfterSeconds());
                outboxRepository.deferWithoutAttempt(
                        task.id(), retryAt, "429 retry_after=" + rl.retryAfterSeconds(), now);
            }
            case TelegramSendResult.TransientFailure tf
                    when mustDeliver(task) && task.attempts() >= MAX_ATTEMPTS ->
                    // An outage, however long, says nothing about the task itself.
                    outboxRepository.deferWithoutAttempt(
                            task.id(), now.plus(REJECTED_RETRY_DELAY), tf.reason(), now);
            case TelegramSendResult.TransientFailure tf ->
                    scheduleRetryOrFail(task, tf.reason(), now);
            case TelegramSendResult.PermanentFailure pf
                    when mustDeliver(task) && isFixableByOperator(pf) -> {
                log.error(
                        "Telegram rejects the bot token or admin chat (status={}); taskId={} waits"
                                + " until it is fixed",
                        pf.statusCode(),
                        task.id());
                outboxRepository.deferWithoutAttempt(
                        task.id(),
                        now.plus(REJECTED_RETRY_DELAY),
                        pf.statusCode() + ": " + LogSanitizer.sanitize(pf.reason()),
                        now);
            }
            case TelegramSendResult.PermanentFailure pf -> {
                log.error(
                        "Permanent Telegram failure taskId={} type={} status={} reason={}",
                        task.id(),
                        task.taskType(),
                        pf.statusCode(),
                        LogSanitizer.sanitize(pf.reason()));
                outboxRepository.markFailed(
                        task.id(),
                        pf.statusCode() + ": " + LogSanitizer.sanitize(pf.reason()),
                        now);
                meterRegistry
                        .counter("outbox_tasks_failed_total", "type", task.taskType())
                        .increment();
            }
        }
    }

    private void scheduleRetryOrFail(OutboxTask task, String reason, Instant now) {
        if (task.attempts() >= MAX_ATTEMPTS) {
            outboxRepository.markFailed(task.id(), reason, now);
            meterRegistry.counter("outbox_tasks_failed_total", "type", task.taskType()).increment();
            return;
        }
        long backoffSec = Math.min(300L, 1L << Math.min(8, task.attempts()));
        outboxRepository.reschedule(
                task.id(), now.plus(Duration.ofSeconds(backoffSec)), reason, now);
    }

    private boolean isInCurrentAdminChat(StoredAlert alert) {
        return alert.adminChatId() == properties.telegram().adminChatId();
    }

    /** A delivery can be late: the alert may have been decided about in the meantime. */
    private List<List<InlineButton>> keyboardFor(StoredAlert alert, long telegramUserId) {
        return "OPEN".equals(alert.resolutionStatus())
                ? buildAlertKeyboard(alert.id(), telegramUserId)
                : resolvedKeyboard(alert);
    }

    private List<List<InlineButton>> resolvedKeyboard(StoredAlert alert) {
        if (!"BANNED".equals(alert.resolutionStatus())) {
            return List.of();
        }
        return List.of(
                List.of(
                        InlineButton.callback(
                                "Bandan chiqarish",
                                callbackTokens.sign(alert.id(), CallbackAction.UNBAN))));
    }

    private List<List<InlineButton>> buildAlertKeyboard(UUID alertId, long telegramUserId) {
        List<InlineButton> secondRow = new ArrayList<>();
        secondRow.add(
                InlineButton.callback(
                        "Xato", callbackTokens.sign(alertId, CallbackAction.FALSE_POSITIVE)));
        AdminPanelLink.memberUrl(properties.telegram().adminPanelBaseUrl(), telegramUserId)
                .ifPresent(url -> secondRow.add(InlineButton.link("Batafsil", url)));
        return List.of(
                List.of(
                        InlineButton.callback(
                                "BAN", callbackTokens.sign(alertId, CallbackAction.BAN)),
                        InlineButton.callback(
                                "Kuzatishda qoldirish",
                                callbackTokens.sign(alertId, CallbackAction.WATCH))),
                List.copyOf(secondRow));
    }

    private void respectRateLimit() {
        long minInterval = properties.telegram().minSendIntervalMs();
        long prev = lastSendEpochMs.get();
        long nowMs = clock.millis();
        long elapsed = nowMs - prev;
        if (prev > 0 && elapsed < minInterval) {
            try {
                Thread.sleep(minInterval - elapsed);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastSendEpochMs.set(clock.millis());
    }
}
