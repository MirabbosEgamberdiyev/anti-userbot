package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ManageWhitelistUseCase {

    boolean addToWhitelist(
            long telegramUserId, long actorTelegramId, String actorDisplayName, String reason);

    boolean removeFromWhitelist(long telegramUserId, long actorTelegramId, String actorDisplayName);

    default boolean addToWhitelistForChat(
            UUID monitoredChatId,
            long telegramUserId,
            Long actorTelegramId,
            String actorDisplayName,
            String reason) {
        return addToWhitelist(
                telegramUserId,
                actorTelegramId != null ? actorTelegramId : 0L,
                actorDisplayName,
                reason);
    }

    default boolean removeFromWhitelistForChat(
            UUID monitoredChatId,
            long telegramUserId,
            Long actorTelegramId,
            String actorDisplayName) {
        return removeFromWhitelist(
                telegramUserId, actorTelegramId != null ? actorTelegramId : 0L, actorDisplayName);
    }

    default long countWhitelisted() {
        return 0L;
    }

    default List<WhitelistEntryView> listWhitelisted(int limit, int offset) {
        return List.of();
    }

    record WhitelistEntryView(
            long telegramUserId,
            String username,
            String displayName,
            String reason,
            Instant updatedAt) {}
}
