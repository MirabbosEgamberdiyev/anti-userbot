package uz.chustpop.antiuserbot.classification.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdFingerprintQueryPort {

    /**
     * Group ads in the time window that share the phone, the exact normalized text, or whose
     * SimHash is within {@code maxHammingDistance} bits (route-independent, so a copy whose route
     * was rephrased is still found).
     */
    List<AdFingerprintCandidate> findRecentCandidates(
            Optional<byte[]> phoneHmac,
            String route,
            long simhash,
            byte[] normalizedTextHash,
            int maxHammingDistance,
            Instant windowStart,
            Instant windowEnd);

    /** Ads saved before {@code savedBefore} and not yet compared with older external messages. */
    List<UUID> findAwaitingExternalCheck(Instant savedBefore, int limit);

    /** Marks the ad as compared; empty when somebody else already did. */
    Optional<AdFingerprintCandidate> claimExternalCheck(UUID fingerprintId);

    record AdFingerprintCandidate(
            UUID id,
            UUID groupMessageId,
            UUID memberId,
            Long telegramUserId,
            String route,
            byte[] phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            Instant groupMessageSentAt,
            Instant createdAt) {}
}
