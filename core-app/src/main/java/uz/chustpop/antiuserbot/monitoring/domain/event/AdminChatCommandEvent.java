package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

public record AdminChatCommandEvent(
        long chatId,
        long actorTelegramUserId,
        String actorUsername,
        Long messageId,
        String text,
        Instant occurredAt,
        Long forwardedChatId,
        String forwardedChatTitle,
        String forwardedChatUsername,
        String forwardedChatType) {

    public AdminChatCommandEvent(
            long chatId, long actorTelegramUserId, String text, Instant occurredAt) {
        this(chatId, actorTelegramUserId, null, null, text, occurredAt, null, null, null, null);
    }

    public AdminChatCommandEvent(
            long chatId,
            long actorTelegramUserId,
            String actorUsername,
            Long messageId,
            String text,
            Instant occurredAt) {
        this(
                chatId,
                actorTelegramUserId,
                actorUsername,
                messageId,
                text,
                occurredAt,
                null,
                null,
                null,
                null);
    }
}
