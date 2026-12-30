package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

/** Published when a bot account is added into a monitored group via {@code new_chat_members}. */
public record GroupBotAddedEvent(
        long chatId,
        String chatTitle,
        long addedByTelegramUserId,
        String addedByUsername,
        String addedByDisplayName,
        long botTelegramUserId,
        String botUsername,
        String botFirstName,
        Instant occurredAt) {}
