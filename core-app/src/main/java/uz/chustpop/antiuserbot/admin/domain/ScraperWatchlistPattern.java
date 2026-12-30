package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

public record ScraperWatchlistPattern(
        UUID id,
        UUID monitoredChatId,
        String patternType,
        String patternValue,
        String label,
        String severity,
        boolean active,
        Long createdByTelegramId,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public boolean isGlobal() {
        return monitoredChatId == null;
    }
}
