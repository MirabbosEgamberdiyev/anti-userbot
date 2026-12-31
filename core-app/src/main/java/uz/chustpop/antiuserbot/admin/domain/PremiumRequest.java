package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

public record PremiumRequest(
        UUID id,
        long requesterTelegramId,
        String requesterUsername,
        String requesterDisplayName,
        UUID monitoredChatId,
        String requestType,
        String planCode,
        PremiumRequestStatus status,
        String notes,
        Long reviewedByTelegramId,
        String reviewNote,
        Instant reviewedAt,
        Instant createdAt,
        Instant updatedAt,
        int version) {}
