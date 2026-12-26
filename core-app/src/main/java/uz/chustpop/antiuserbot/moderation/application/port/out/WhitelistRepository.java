package uz.chustpop.antiuserbot.moderation.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WhitelistRepository {

    boolean isWhitelisted(UUID memberId);

    /** Latest of the active whitelist entry and the last FALSE_POSITIVE decision. */
    Optional<Instant> findClearedAt(UUID memberId);

    void upsertWhitelist(UUID id, UUID memberId, String addedByActor, String reason, Instant now);

    boolean deactivateWhitelist(UUID memberId, Instant now);

    default long countActive() {
        return 0L;
    }

    default List<WhitelistEntryRecord> findActiveEntries(int limit, int offset) {
        return List.of();
    }

    record WhitelistEntryRecord(
            long telegramUserId,
            String username,
            String displayName,
            String reason,
            Instant updatedAt) {}
}
