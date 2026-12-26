package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

/**
 * The bot's own membership changed in a chat ({@code my_chat_member}).
 *
 * @param oldStatus previous status, or {@code null} when Telegram did not send it
 */
public record BotMembershipUpdatedEvent(
        long chatId,
        String chatTitle,
        String chatType,
        String newStatus,
        Long actorTelegramUserId,
        Instant occurredAt,
        String oldStatus,
        String chatUsername,
        String actorUsername,
        String actorDisplayName) {

    public BotMembershipUpdatedEvent(
            long chatId,
            String chatTitle,
            String chatType,
            String newStatus,
            Long actorTelegramUserId,
            Instant occurredAt) {
        this(
                chatId,
                chatTitle,
                chatType,
                newStatus,
                actorTelegramUserId,
                occurredAt,
                null,
                null,
                null,
                null);
    }

    public BotMembershipUpdatedEvent(
            long chatId,
            String chatTitle,
            String chatType,
            String newStatus,
            Long actorTelegramUserId,
            Instant occurredAt,
            String oldStatus) {
        this(
                chatId,
                chatTitle,
                chatType,
                newStatus,
                actorTelegramUserId,
                occurredAt,
                oldStatus,
                null,
                null,
                null);
    }
}
