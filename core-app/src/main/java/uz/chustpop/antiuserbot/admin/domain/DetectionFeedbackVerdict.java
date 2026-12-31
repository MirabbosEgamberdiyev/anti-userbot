package uz.chustpop.antiuserbot.admin.domain;

import java.util.Locale;

public enum DetectionFeedbackVerdict {
    CONFIRMED_SUSPICIOUS,
    FALSE_POSITIVE,
    NEEDS_REVIEW,
    INSUFFICIENT_EVIDENCE;

    public static DetectionFeedbackVerdict fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Verdict is required");
        }
        return DetectionFeedbackVerdict.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
