package uz.chustpop.antiuserbot.detection.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.RiskSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.detection.domain.RiskLevel;

public interface RiskAssessmentRepository {

    Optional<RiskLevel> findCurrentLevel(UUID memberId);

    /** Members whose current level is above LOW. */
    List<UUID> findElevatedMembers();

    /**
     * Serializes evaluation of one member until the current transaction ends, so concurrent updates
     * for the same member cannot race on the "current assessment" row or the evidence count.
     */
    void lockMember(UUID memberId);

    void recordCurrentAssessment(
            UUID assessmentId,
            UUID memberId,
            RiskLevel level,
            int score,
            String explanation,
            Instant now);

    SuspiciousMemberPage findSuspiciousMembers(String levelFilter, String cursor, int limit);

    default SuspiciousMemberPage findSuspiciousMembersForChat(
            UUID monitoredChatId, String levelFilter, String cursor, int limit) {
        return findSuspiciousMembers(levelFilter, cursor, limit);
    }

    List<RiskSnapshot> findHistory(UUID memberId);

    DetectionStats computeStats(Instant from, Instant to);

    default DetectionStats computeStatsForChat(UUID monitoredChatId, Instant from, Instant to) {
        return computeStats(from, to);
    }
}
