package uz.chustpop.antiuserbot.detection.domain;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class RiskDecisionEngine {

    private RiskDecisionEngine() {}

    public static RiskEvaluationOutcome evaluate(
            List<EvidenceItem> allEvidences, boolean whitelisted, boolean protectedAdmin) {
        if (allEvidences == null || allEvidences.isEmpty()) {
            return new RiskEvaluationOutcome(RiskLevel.LOW, 0, "Shubhali dalil yo'q", false, false);
        }

        long a1Count = allEvidences.stream().filter(e -> e.signalCode() == SignalCode.A1).count();
        long a3Count = allEvidences.stream().filter(e -> e.signalCode() == SignalCode.A3).count();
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
                        100, allEvidences.stream().mapToInt(e -> e.signalCode().baseScore()).sum());

        boolean hasDecisiveSignal = a1Count > 0 || a3Count > 0;
        boolean suppressedByWhitelistOrAdmin =
                (whitelisted || protectedAdmin) && !hasDecisiveSignal;
        boolean notifyImmediate =
                !suppressedByWhitelistOrAdmin
                        && (level == RiskLevel.HIGH || level == RiskLevel.CRITICAL);
        boolean includeInDigest = !suppressedByWhitelistOrAdmin && level == RiskLevel.MEDIUM;

        String explanation =
                allEvidences.stream()
                        .sorted((x, y) -> y.occurredAt().compareTo(x.occurredAt()))
                        .limit(3)
                        .map(e -> "[" + e.signalCode().name() + "] " + e.summary())
                        .collect(Collectors.joining("; "));

        return new RiskEvaluationOutcome(
                level, score, explanation, notifyImmediate, includeInDigest);
    }

    public record EvidenceItem(
            SignalCode signalCode,
            String dedupKey,
            Instant occurredAt,
            String externalLink,
            String summary) {}

    public record RiskEvaluationOutcome(
            RiskLevel riskLevel,
            int riskScore,
            String explanation,
            boolean notifyImmediate,
            boolean includeInDigest) {}
}
