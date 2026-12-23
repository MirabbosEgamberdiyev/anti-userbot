package uz.chustpop.antiuserbot.detection.domain.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RiskEvaluatedEvent(
        UUID memberId,
        long telegramUserId,
        String riskLevel,
        int riskScore,
        String explanation,
        boolean notifyImmediate,
        boolean includeInDigest,
        List<EvidenceLine> recentEvidences,
        Instant evaluatedAt) {

    public record EvidenceLine(
            String signalCode, Instant occurredAt, String summary, String externalLink) {}
}
