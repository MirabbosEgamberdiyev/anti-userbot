package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

public record Subscription(
        UUID id,
        UUID monitoredChatId,
        long ownerTelegramId,
        String ownerUsername,
        UUID sourceRequestId,
        String planCode,
        SubscriptionStatus status,
        Instant startsAt,
        Instant endsAt,
        Long activatedByTelegramId,
        String notes,
        Instant createdAt,
        Instant updatedAt,
        int version) {

    public boolean isEffectiveAt(Instant now) {
        if (status != SubscriptionStatus.ACTIVE) {
            return false;
        }
        return endsAt == null || endsAt.isAfter(now);
    }
}
