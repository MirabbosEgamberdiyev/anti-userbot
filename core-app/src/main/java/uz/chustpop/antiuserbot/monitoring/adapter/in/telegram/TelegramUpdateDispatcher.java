package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import uz.chustpop.antiuserbot.monitoring.adapter.in.telegram.TelegramUpdatePayload.CallbackQuery;
import uz.chustpop.antiuserbot.monitoring.adapter.in.telegram.TelegramUpdatePayload.ChatJoinRequest;
import uz.chustpop.antiuserbot.monitoring.adapter.in.telegram.TelegramUpdatePayload.ChatMemberUpdated;
import uz.chustpop.antiuserbot.monitoring.adapter.in.telegram.TelegramUpdatePayload.MessageReactionUpdated;
import uz.chustpop.antiuserbot.monitoring.adapter.in.telegram.TelegramUpdatePayload.TelegramMessage;
import uz.chustpop.antiuserbot.monitoring.adapter.in.telegram.TelegramUpdatePayload.TelegramUser;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.TelegramActor;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.TelegramUpdateCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.UpdateKind;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupBotAddedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMessageWatchlistEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMigratedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

/**
 * Translates Telegram update payloads (from either webhook or long polling) into application
 * commands.
 */
@Component
public class TelegramUpdateDispatcher {

    private static final Logger log = LoggerFactory.getLogger(TelegramUpdateDispatcher.class);

    private final ProcessTelegramUpdateUseCase processUpdateUseCase;
    private final ApplicationEventPublisher eventPublisher;
    private final AntiUserbotProperties properties;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public TelegramUpdateDispatcher(
            ProcessTelegramUpdateUseCase processUpdateUseCase,
            ApplicationEventPublisher eventPublisher,
            AntiUserbotProperties properties,
            MonitoredGroupProvider monitoredGroupProvider,
            TransactionTemplate transaction,
            Clock clock) {
        this.processUpdateUseCase = processUpdateUseCase;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.transaction = transaction;
        this.clock = clock;
    }

    /**
     * Dispatches one update. Group updates are processed and deduplicated by {@code update_id}
     * first; admin commands and bot-membership prompts are published only for a fresh update, so a
     * redelivered update (polling retry, webhook retry) never runs an admin command twice. Callback
     * queries are deduplicated by their handlers inside their own transaction.
     *
     * @throws RuntimeException when processing failed and the update should be redelivered
     */
    public void dispatch(TelegramUpdatePayload payload) {
        if (payload == null || payload.updateId() == null) {
            return;
        }
        if (payload.callbackQuery() != null) {
            dispatchCallback(payload.updateId(), payload.callbackQuery());
            return;
        }
        TelegramUpdateCommand command = toCommand(payload);
        if (command.kind() != UpdateKind.IGNORED
                && command.chatId() != 0L
                && !monitoredGroupProvider.isMonitored(command.chatId())) {
            log.debug(
                    "Observed Telegram update from non-monitored chatId={} kind={}",
                    command.chatId(),
                    command.kind());
        }
        if (payload.myChatMember() != null) {
            // Marked as processed only together with the warning it causes: losing the group must
            // not go unnoticed because the database failed between the two.
            transaction.executeWithoutResult(
                    tx -> {
                        if (processUpdateUseCase.process(command)) {
                            publishBotMembership(payload.myChatMember());
                        }
                    });
            return;
        }
        if (isMigrationOfTheWatchedGroup(payload.message())) {
            TelegramMessage msg = payload.message();
            transaction.executeWithoutResult(
                    tx -> {
                        if (processUpdateUseCase.process(command)) {
                            eventPublisher.publishEvent(
                                    new GroupMigratedEvent(
                                            msg.chat().id(),
                                            msg.migrateToChatId(),
                                            msg.chat().title()));
                        }
                    });
            return;
        }
        if (!processUpdateUseCase.process(command)) {
            log.debug("Skipped duplicate Telegram updateId={}", payload.updateId());
            return;
        }
        publishGroupAntiScraperSignals(payload);
        if (isAdminOrPrivateMessage(payload.message())) {
            TelegramMessage msg = payload.message();
            TelegramUpdatePayload.TelegramChat forwarded = msg.forwardedChat();
            String text = msg.effectiveText() != null ? msg.effectiveText().trim() : "";
            eventPublisher.publishEvent(
                    new AdminChatCommandEvent(
                            msg.chat().id(),
                            msg.from().id(),
                            msg.from().username(),
                            msg.messageId(),
                            text,
                            clock.instant(),
                            forwarded != null ? forwarded.id() : null,
                            forwarded != null ? forwarded.title() : null,
                            forwarded != null ? forwarded.username() : null,
                            forwarded != null ? forwarded.type() : null));
        }
    }

    private void publishGroupAntiScraperSignals(TelegramUpdatePayload payload) {
        TelegramMessage msg =
                payload.message() != null
                        ? payload.message()
                        : (payload.editedMessage() != null
                                ? payload.editedMessage()
                                : payload.channelPost());
        if (msg == null || msg.chat() == null || msg.chat().id() == null) {
            return;
        }
        long chatId = msg.chat().id();
        if (!monitoredGroupProvider.isMonitored(chatId)) {
            return;
        }
        if (msg.newChatMembers() != null && !msg.newChatMembers().isEmpty()) {
            long actorId = msg.from() != null && msg.from().id() != null ? msg.from().id() : 0L;
            String actorUsername = msg.from() != null ? msg.from().username() : null;
            String actorName = formatDisplayName(msg.from());
            for (TelegramUser joined : msg.newChatMembers()) {
                if (joined != null && Boolean.TRUE.equals(joined.isBot()) && joined.id() != null) {
                    eventPublisher.publishEvent(
                            new GroupBotAddedEvent(
                                    chatId,
                                    msg.chat().title(),
                                    actorId,
                                    actorUsername,
                                    actorName,
                                    joined.id(),
                                    joined.username(),
                                    joined.firstName(),
                                    clock.instant()));
                }
            }
        }
        String text = msg.effectiveText();
        if (text != null && !text.isBlank() && msg.messageId() != null) {
            Long authorId = msg.from() != null ? msg.from().id() : null;
            String authorUsername = msg.from() != null ? msg.from().username() : null;
            String authorName = formatDisplayName(msg.from());
            eventPublisher.publishEvent(
                    new GroupMessageWatchlistEvent(
                            chatId,
                            msg.chat().title(),
                            msg.messageId(),
                            authorId,
                            authorUsername,
                            authorName,
                            text,
                            msg.date() != null
                                    ? Instant.ofEpochSecond(msg.date())
                                    : clock.instant()));
        }
    }

    private boolean isMigrationOfTheWatchedGroup(TelegramMessage msg) {
        return msg != null
                && msg.migrateToChatId() != null
                && msg.chat() != null
                && msg.chat().id() != null
                && monitoredGroupProvider.isMonitored(msg.chat().id());
    }

    private void publishBotMembership(ChatMemberUpdated mcm) {
        Long chatId = mcm.chat() != null ? mcm.chat().id() : null;
        String title = mcm.chat() != null ? mcm.chat().title() : null;
        String chatUsername = mcm.chat() != null ? mcm.chat().username() : null;
        String type = mcm.chat() != null ? mcm.chat().type() : null;
        String status = mcm.newChatMember() != null ? mcm.newChatMember().status() : null;
        String oldStatus = mcm.oldChatMember() != null ? mcm.oldChatMember().status() : null;
        Long actorId = mcm.from() != null ? mcm.from().id() : null;
        String actorUsername = mcm.from() != null ? mcm.from().username() : null;
        String actorName = formatDisplayName(mcm.from());
        log.info(
                "Observed bot membership update chatId={} type={} status={} oldStatus={}",
                chatId,
                type,
                status,
                oldStatus);
        if (chatId != null && status != null) {
            eventPublisher.publishEvent(
                    new BotMembershipUpdatedEvent(
                            chatId,
                            title,
                            type,
                            status,
                            actorId,
                            clock.instant(),
                            oldStatus,
                            chatUsername,
                            actorUsername,
                            actorName));
        }
    }

    private static String formatDisplayName(TelegramUser user) {
        if (user == null) {
            return null;
        }
        String first = user.firstName() != null ? user.firstName().trim() : "";
        String last = user.lastName() != null ? user.lastName().trim() : "";
        String combined = (first + " " + last).trim();
        return combined.isEmpty() ? null : combined;
    }

    /**
     * Slash commands, plain-text replies, or forwarded messages from the admin chat or any private
     * chat (for admin and active client interactive prompts). Authorization is enforced by the
     * command handler; strangers sending plain text are silently ignored.
     */
    private boolean isAdminOrPrivateMessage(TelegramMessage msg) {
        if (msg == null
                || msg.chat() == null
                || msg.chat().id() == null
                || msg.from() == null
                || msg.from().id() == null
                || Boolean.TRUE.equals(msg.from().isBot())) {
            return false;
        }
        String text = msg.effectiveText();
        boolean isSlash = text != null && text.trim().startsWith("/");
        boolean hasText = text != null && !text.isBlank();
        if (Objects.equals(msg.chat().id(), properties.telegram().adminChatId())) {
            return isSlash || hasText || msg.forwardedChat() != null;
        }
        return "private".equalsIgnoreCase(msg.chat().type())
                && (isSlash || hasText || msg.forwardedChat() != null);
    }

    private void dispatchCallback(long updateId, CallbackQuery cq) {
        if (cq.from() == null
                || cq.from().id() == null
                || cq.message() == null
                || cq.message().chat() == null) {
            return;
        }
        eventPublisher.publishEvent(
                new TelegramCallbackReceivedEvent(
                        updateId,
                        cq.id(),
                        cq.from().id(),
                        cq.from().username(),
                        cq.message().chat().id(),
                        cq.message().messageId() != null ? cq.message().messageId() : 0L,
                        cq.data(),
                        clock.instant()));
    }

    private TelegramUpdateCommand toCommand(TelegramUpdatePayload payload) {
        Instant now = clock.instant();
        if (payload.message() != null) {
            return fromMessage(payload.updateId(), UpdateKind.MESSAGE, payload.message(), now);
        }
        if (payload.editedMessage() != null) {
            return fromMessage(
                    payload.updateId(), UpdateKind.EDITED_MESSAGE, payload.editedMessage(), now);
        }
        if (payload.channelPost() != null) {
            return fromMessage(payload.updateId(), UpdateKind.MESSAGE, payload.channelPost(), now);
        }
        if (payload.editedChannelPost() != null) {
            return fromMessage(
                    payload.updateId(),
                    UpdateKind.EDITED_MESSAGE,
                    payload.editedChannelPost(),
                    now);
        }
        if (payload.chatMember() != null) {
            ChatMemberUpdated cm = payload.chatMember();
            TelegramUser targetUser =
                    cm.newChatMember() != null && cm.newChatMember().user() != null
                            ? cm.newChatMember().user()
                            : cm.from();
            String status = cm.newChatMember() != null ? cm.newChatMember().status() : null;
            String oldStatus = cm.oldChatMember() != null ? cm.oldChatMember().status() : null;
            return new TelegramUpdateCommand(
                    payload.updateId(),
                    UpdateKind.CHAT_MEMBER,
                    cm.chat() != null && cm.chat().id() != null ? cm.chat().id() : 0L,
                    null,
                    null,
                    toActor(targetUser),
                    null,
                    cm.date() != null ? Instant.ofEpochSecond(cm.date()) : now,
                    status,
                    null,
                    null,
                    oldStatus);
        }
        if (payload.chatJoinRequest() != null) {
            ChatJoinRequest req = payload.chatJoinRequest();
            return new TelegramUpdateCommand(
                    payload.updateId(),
                    UpdateKind.CHAT_JOIN_REQUEST,
                    req.chat() != null && req.chat().id() != null ? req.chat().id() : 0L,
                    null,
                    null,
                    toActor(req.from()),
                    null,
                    req.date() != null ? Instant.ofEpochSecond(req.date()) : now,
                    null,
                    null,
                    req.bio());
        }
        if (payload.messageReaction() != null) {
            MessageReactionUpdated rx = payload.messageReaction();
            return new TelegramUpdateCommand(
                    payload.updateId(),
                    UpdateKind.MESSAGE_REACTION,
                    rx.chat() != null && rx.chat().id() != null ? rx.chat().id() : 0L,
                    rx.messageId(),
                    null,
                    toActor(rx.user()),
                    null,
                    rx.date() != null ? Instant.ofEpochSecond(rx.date()) : now,
                    null,
                    null,
                    null);
        }
        return new TelegramUpdateCommand(
                payload.updateId(),
                UpdateKind.IGNORED,
                0L,
                null,
                null,
                null,
                null,
                now,
                null,
                null,
                null);
    }

    private TelegramUpdateCommand fromMessage(
            long updateId, UpdateKind kind, TelegramMessage msg, Instant now) {
        long timestampSec =
                kind == UpdateKind.EDITED_MESSAGE && msg.editDate() != null
                        ? msg.editDate()
                        : (msg.date() != null ? msg.date() : now.getEpochSecond());
        return new TelegramUpdateCommand(
                updateId,
                kind,
                msg.chat() != null && msg.chat().id() != null ? msg.chat().id() : 0L,
                msg.messageId(),
                msg.senderChat() != null ? msg.senderChat().id() : null,
                toActor(msg.from()),
                msg.effectiveText(),
                Instant.ofEpochSecond(timestampSec),
                null,
                null,
                null);
    }

    private static TelegramActor toActor(TelegramUser user) {
        if (user == null || user.id() == null) {
            return null;
        }
        return new TelegramActor(
                user.id(),
                user.username(),
                user.firstName(),
                user.lastName(),
                Boolean.TRUE.equals(user.isBot()));
    }
}
