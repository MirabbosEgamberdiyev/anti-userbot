package uz.chustpop.antiuserbot.admin.domain;

import java.util.Locale;

public enum SubscriptionStatus {
    PENDING_PAYMENT,
    ACTIVE,
    EXPIRED,
    SUSPENDED,
    CANCELLED;

    public static SubscriptionStatus fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Subscription status is required");
        }
        return SubscriptionStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
