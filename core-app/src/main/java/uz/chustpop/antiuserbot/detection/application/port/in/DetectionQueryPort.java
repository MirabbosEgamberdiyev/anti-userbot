package uz.chustpop.antiuserbot.detection.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DetectionQueryPort {

    SuspiciousMemberPage listSuspiciousMembers(String level, String cursor, int limit);

    Optional<SuspiciousMemberDetail> getMemberDetail(long telegramUserId);

    DetectionStats getStats(Instant from, Instant to);

    record SuspiciousMemberPage(List<SuspiciousMemberSummary> items, String nextCursor) {}

    record SuspiciousMemberSummary(
            UUID memberId,
            long telegramUserId,
            String currentUsername,
            String firstName,
            String membershipStatus,
            String riskLevel,
            int riskScore,
            String explanation,
            Instant assessedAt) {}

    record SuspiciousMemberDetail(
            UUID memberId,
            long telegramUserId,
            String currentUsername,
            List<String> previousUsernames,
            String firstName,
            String lastName,
            Instant joinedAt,
            String membershipStatus,
            RiskSnapshot currentRisk,
            List<RiskSnapshot> riskHistory,
            List<EvidenceView> evidences) {}

    record RiskSnapshot(
            String riskLevel,
            int riskScore,
            String explanation,
            boolean current,
            Instant assessedAt) {}

    record EvidenceView(
            UUID id, String signalCode, Instant occurredAt, String externalLink, String summary) {}

    record DetectionStats(
            long alertsTotal,
            long highAlerts,
            long criticalAlerts,
            long bansCount,
            long falsePositivesCount,
            double falsePositiveRate) {}
}
