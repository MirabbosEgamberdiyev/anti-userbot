package uz.chustpop.antiuserbot.monitoring.domain;

import java.time.Instant;
import java.util.UUID;

/** An admin note attached to a member within a specific monitored chat. */
public record MemberNote(
        UUID id,
        UUID monitoredChatId,
        UUID memberId,
        Long authorTelegramId,
        String authorDisplayName,
        String noteText,
        Instant createdAt) {}
