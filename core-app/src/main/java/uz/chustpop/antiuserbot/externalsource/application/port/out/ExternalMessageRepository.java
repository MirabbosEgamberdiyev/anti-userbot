package uz.chustpop.antiuserbot.externalsource.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ExternalMessageRepository {

    Optional<UUID> insertIfAbsent(NewExternalMessage message);

    Optional<StoredContent> findContent(long sourceChatId, long messageId);

    record StoredContent(
            Instant publishedAt, String route, long simhash, byte[] normalizedTextHash) {}

    /**
     * Updates the analysed content of an already stored message after an edit in the source chat;
     * returns its id, or empty when the message was never stored.
     */
    Optional<UUID> updateEditedContent(NewExternalMessage message);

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
            Long forwardOriginUserId,
            Long forwardOriginChatId,
            Instant publishedAt,
            Instant createdAt) {}
}
