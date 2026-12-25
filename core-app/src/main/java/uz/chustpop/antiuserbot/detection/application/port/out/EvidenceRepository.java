package uz.chustpop.antiuserbot.detection.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import uz.chustpop.antiuserbot.detection.domain.SignalCode;

public interface EvidenceRepository {

    boolean insertIfAbsent(NewEvidence evidence);

    List<StoredEvidence> findByMemberId(UUID memberId);

    /**
     * Distinct external sources with A1 evidence recorded for the member after {@code since},
     * counting the current one.
     */
    long countDistinctLeakSourcesForMember(UUID memberId, UUID currentSourceId, Instant since);

    record NewEvidence(
            UUID id,
            UUID memberId,
            SignalCode signalCode,
            Instant occurredAt,
            String externalLink,
            String summary,
            Map<String, Object> details,
            String dedupKey,
            Instant createdAt) {}

    record StoredEvidence(
            UUID id,
            SignalCode signalCode,
            String dedupKey,
            Instant occurredAt,
            String externalLink,
            String summary,
            Instant createdAt) {}
}
