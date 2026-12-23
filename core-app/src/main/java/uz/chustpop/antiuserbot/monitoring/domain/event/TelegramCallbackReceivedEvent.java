package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

public record TelegramCallbackReceivedEvent(
        long updateId,
        String callbackQueryId,
        long fromTelegramUserId,
        String fromUsername,
        long chatId,
        long messageId,
        String callbackData,
        Instant receivedAt) {}
