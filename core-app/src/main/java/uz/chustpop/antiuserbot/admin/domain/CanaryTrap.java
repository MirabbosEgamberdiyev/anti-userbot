package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

public record CanaryTrap(
        UUID id,
        UUID monitoredChatId,
        String canaryCode,
        String messageText,
        boolean hasPhone,
        Long postedTelegramMessageId,
        Instant postedAt,
        long createdByTelegramId,
        String status,
        Instant triggeredAt,
        Long leakDelaySeconds,
        String reportedSourceLabel,
        String notes,
        Instant createdAt,
        Instant updatedAt,
        long version) {}
