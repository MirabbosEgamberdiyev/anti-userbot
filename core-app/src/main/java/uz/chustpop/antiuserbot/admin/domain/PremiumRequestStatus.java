package uz.chustpop.antiuserbot.admin.domain;

import java.util.Locale;

public enum PremiumRequestStatus {
    PENDING,
    UNDER_REVIEW,
    APPROVED,
    REJECTED,
    CANCELLED;

    public boolean isOpen() {
        return this == PENDING || this == UNDER_REVIEW;
    }

    public static PremiumRequestStatus fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Status is required");
        }
        return PremiumRequestStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
