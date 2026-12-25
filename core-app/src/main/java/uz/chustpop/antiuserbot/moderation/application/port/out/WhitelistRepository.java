package uz.chustpop.antiuserbot.moderation.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface WhitelistRepository {

    boolean isWhitelisted(UUID memberId);

    /** Latest of the active whitelist entry and the last FALSE_POSITIVE decision. */
    Optional<Instant> findClearedAt(UUID memberId);

    void upsertWhitelist(UUID id, UUID memberId, String addedByActor, String reason, Instant now);

    boolean deactivateWhitelist(UUID memberId, Instant now);
}
