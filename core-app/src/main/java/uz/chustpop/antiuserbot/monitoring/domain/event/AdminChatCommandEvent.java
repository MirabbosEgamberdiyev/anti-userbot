package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

public record AdminChatCommandEvent(
        long chatId,
        long actorTelegramUserId,
        String actorUsername,
        Long messageId,
        String text,
        Instant occurredAt) {

    public AdminChatCommandEvent(
            long chatId, long actorTelegramUserId, String text, Instant occurredAt) {
        this(chatId, actorTelegramUserId, null, null, text, occurredAt);
    }
}
