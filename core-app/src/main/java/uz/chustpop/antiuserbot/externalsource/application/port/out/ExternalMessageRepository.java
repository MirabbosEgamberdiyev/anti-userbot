package uz.chustpop.antiuserbot.externalsource.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExternalMessageRepository {

    Optional<UUID> insertIfAbsent(NewExternalMessage message);

    Optional<StoredContent> findContent(long sourceChatId, long messageId);

    /**
     * Passenger ads whose text appeared in the given time and that match no group ad yet, oldest
     * first.
     */
    List<StoredExternalMessage> findUnmatchedPassengerAds(Instant from, Instant to, int limit);

    /**
     * Passenger ads this author posted outside in the given time, also as they were before an edit,
     * oldest first. Without copies from the group and forwards of somebody else's message.
     *
     * @param exceptId message whose current text is not wanted
     */
    List<OwnPost> findOwnPassengerAds(
            long externalAuthorId, UUID exceptId, Instant from, Instant to, int limit);

    record OwnPost(
            String route,
            byte[] phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            Instant contentSince) {}

    /**
     * @param contentSince when the current text appeared: the publication or the edit replacing it
     */
    record StoredExternalMessage(
            UUID id,
            UUID externalSourceId,
            long sourceChatId,
            long messageId,
            Long externalAuthorId,
            String externalAuthorUsername,
            String messageLink,
            String messageType,
            String maskedText,
            String route,
            byte[] phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            int textTokens,
            Long forwardOriginUserId,
            Long forwardOriginChatId,
            Instant contentSince) {}

    /**
     * @param copied the message is already known to be a copy of a group ad
     */
    record StoredContent(
            Instant contentSince,
            String route,
            byte[] phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            boolean copied) {}

    /**
     * Updates the analysed content of an already stored message after an edit in the source chat;
     * returns its id, or empty when the message was never stored.
     */
    Optional<UUID> updateEditedContent(NewExternalMessage message, Instant contentSince);

    record NewExternalMessage(
            UUID id,
            UUID externalSourceId,
            long sourceChatId,
            long messageId,
            Long externalAuthorId,
            String externalAuthorUsername,
            String messageLink,
            String messageType,
            String maskedText,
            String route,
            byte[] phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            int textTokens,
            Long forwardOriginUserId,
            Long forwardOriginChatId,
            Instant publishedAt,
            Instant createdAt) {}
}
