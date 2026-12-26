package uz.chustpop.antiuserbot.classification.application.port.out;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.classification.application.port.in.AdFingerprintQueryPort.AdFingerprintCandidate;

public interface AdFingerprintRepository {

    void saveIfAbsent(NewAdFingerprint fingerprint);

    List<AdFingerprintCandidate> findCandidates(
            long groupChatId,
            long formerGroupChatId,
            Optional<byte[]> phoneHmac,
            String route,
            long simhash,
            byte[] normalizedTextHash,
            int maxHammingDistance,
            Instant windowStart,
            Instant windowEnd);

    List<UUID> findAwaitingExternalCheck(Instant savedBefore, int limit);

    Optional<AdFingerprintCandidate> claimExternalCheck(UUID fingerprintId);

    /**
     * @param contentSince when this text appeared: the sending, or the edit that brought it
     */
    record NewAdFingerprint(
            UUID id,
            UUID groupMessageId,
            UUID memberId,
            Long telegramUserId,
            String route,
            LocalDate adDay,
            Integer passengerCount,
            String timeWindow,
            byte[] phoneEncrypted,
            byte[] phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            Instant contentSince,
            Instant createdAt) {}
}
