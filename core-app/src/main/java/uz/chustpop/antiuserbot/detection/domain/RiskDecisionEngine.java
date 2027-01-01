package uz.chustpop.antiuserbot.detection.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class RiskDecisionEngine {

    private RiskDecisionEngine() {}

    public static RiskEvaluationOutcome evaluate(
            List<EvidenceItem> allEvidences, boolean whitelisted, boolean protectedAdmin) {
        if (allEvidences == null || allEvidences.isEmpty()) {
            return new RiskEvaluationOutcome(RiskLevel.LOW, 0, "Shubhali dalil yo'q", false, false);
        }

        // Deduplicate correlated signals originating from the exact same underlying event
        // (same non-blank dedupKey): e.g., A1 + A3 for the same leakMatchId must not double-count
        // score or inflate event count.
        List<EvidenceItem> distinctForScoring = deduplicateByEventKey(allEvidences);

        long a1Count =
                allEvidences.stream()
                        .filter(e -> e.signalCode() == SignalCode.A1)
                        .map(
                                e ->
                                        hasKey(e.dedupKey())
                                                ? e.dedupKey()
                                                : "a1-" + System.identityHashCode(e))
                        .distinct()
                        .count();
        long a3Count =
                allEvidences.stream()
                        .filter(e -> e.signalCode() == SignalCode.A3)
                        .map(
                                e ->
                                        hasKey(e.dedupKey())
                                                ? e.dedupKey()
                                                : "a3-" + System.identityHashCode(e))
                        .distinct()
                        .count();
        Set<SignalCode> bSignals =
                allEvidences.stream()
                        .map(EvidenceItem::signalCode)
                        .filter(c -> c == SignalCode.B1 || c == SignalCode.B2)
                        .collect(Collectors.toSet());
        Set<SignalCode> cSignals =
                allEvidences.stream()
                        .map(EvidenceItem::signalCode)
                        .filter(c -> c == SignalCode.C1 || c == SignalCode.C2)
                        .collect(Collectors.toSet());

        RiskLevel level;
        if (a1Count >= 2 || a3Count >= 1) {
            level = RiskLevel.CRITICAL;
        } else if (a1Count == 1) {
            level = RiskLevel.HIGH;
        } else if (!bSignals.isEmpty() && (bSignals.size() + cSignals.size()) >= 2) {
            level = RiskLevel.MEDIUM;
        } else {
            level = RiskLevel.LOW;
        }

        int score =
                Math.min(
                        100,
                        distinctForScoring.stream()
                                .mapToInt(e -> e.signalCode().baseScore())
                                .sum());

        boolean hasDecisiveSignal = a1Count > 0 || a3Count > 0;
        boolean suppressedByWhitelistOrAdmin =
                (whitelisted || protectedAdmin) && !hasDecisiveSignal;
        boolean notifyImmediate =
                !suppressedByWhitelistOrAdmin
                        && (level == RiskLevel.HIGH || level == RiskLevel.CRITICAL);
        boolean includeInDigest = !suppressedByWhitelistOrAdmin && level == RiskLevel.MEDIUM;

        String explanation =
                distinctForScoring.stream()
                        .sorted((x, y) -> y.occurredAt().compareTo(x.occurredAt()))
                        .limit(3)
                        .map(e -> "[" + e.signalCode().name() + "] " + e.summary())
                        .collect(Collectors.joining("; "));

        return new RiskEvaluationOutcome(
                level, score, explanation, notifyImmediate, includeInDigest);
    }

    private static List<EvidenceItem> deduplicateByEventKey(List<EvidenceItem> items) {
        Map<String, EvidenceItem> byKey = new LinkedHashMap<>();
        int anonCounter = 0;
        for (EvidenceItem item : items) {
            String key =
                    hasKey(item.dedupKey()) ? item.dedupKey().trim() : "__anon_" + (anonCounter++);
            EvidenceItem prev = byKey.get(key);
            if (prev == null
                    || item.signalCode().baseScore() > prev.signalCode().baseScore()
                    || (item.signalCode().baseScore() == prev.signalCode().baseScore()
                            && item.occurredAt().isAfter(prev.occurredAt()))) {
                byKey.put(key, item);
            }
        }
        return List.copyOf(byKey.values());
    }

    private static boolean hasKey(String key) {
        return key != null && !key.isBlank();
    }

    public record EvidenceItem(
            SignalCode signalCode,
            String dedupKey,
            Instant occurredAt,
            String externalLink,
            String summary) {}

    public enum ReviewRecommendation {
        /** No suspicious pattern requiring human review. */
        NONE,
        /** Moderate / indirect signals only — keep in digest for human review, never escalate. */
        NEEDS_REVIEW,
        /** Decisive cross-group copy/theft evidence — alert human admin for explicit decision. */
        RECOMMEND_ACTION
    }

    public record RiskEvaluationOutcome(
            RiskLevel riskLevel,
            int riskScore,
            String explanation,
            boolean notifyImmediate,
            boolean includeInDigest) {

        public ReviewRecommendation reviewRecommendation() {
            if (notifyImmediate) {
                return ReviewRecommendation.RECOMMEND_ACTION;
            }
            if (includeInDigest) {
                return ReviewRecommendation.NEEDS_REVIEW;
            }
            return ReviewRecommendation.NONE;
        }
    }
}
