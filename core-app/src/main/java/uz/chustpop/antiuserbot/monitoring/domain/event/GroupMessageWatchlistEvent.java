package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

/** Published for fresh group messages so watchlist rules can detect rival bot/VIP promotions. */
public record GroupMessageWatchlistEvent(
        long chatId,
        String chatTitle,
        long messageId,
        Long authorTelegramUserId,
        String authorUsername,
        String authorDisplayName,
        String text,
        Instant sentAt) {}
