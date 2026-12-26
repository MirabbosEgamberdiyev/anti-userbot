package uz.chustpop.antiuserbot.detection.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DetectionQueryPort {

    SuspiciousMemberPage listSuspiciousMembers(String level, String cursor, int limit);

    default SuspiciousMemberPage listSuspiciousMembersForChat(
            UUID monitoredChatId, String level, String cursor, int limit) {
        return listSuspiciousMembers(level, cursor, limit);
    }

    Optional<SuspiciousMemberDetail> getMemberDetail(long telegramUserId);

    default Optional<SuspiciousMemberDetail> getMemberDetailForChat(
            UUID monitoredChatId, long telegramUserId) {
        return getMemberDetail(telegramUserId);
    }

    DetectionStats getStats(Instant from, Instant to);

    default DetectionStats getStatsForChat(UUID monitoredChatId, Instant from, Instant to) {
        return getStats(from, to);
    }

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
            String bio,
            Boolean hasProfilePhoto,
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
