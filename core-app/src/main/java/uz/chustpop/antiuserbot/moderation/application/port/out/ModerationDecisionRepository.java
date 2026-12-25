package uz.chustpop.antiuserbot.moderation.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort.ModerationDecisionView;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;

public interface ModerationDecisionRepository {

    List<ModerationDecisionView> findDecisionsForMember(UUID memberId);

    boolean tryInsertActiveBan(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant unbanAvailableUntil,
            Instant decidedAt);

    Optional<ActiveBanRecord> findActiveBan(UUID memberId);

    void deactivateActiveBanAndRecordUnban(
            UUID unbanDecisionId,
            UUID memberId,
            UUID adminAlertId,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant decidedAt);

    void insertNonBanDecision(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            DecisionType decisionType,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant decidedAt);

    record ActiveBanRecord(UUID decisionId, Instant unbanAvailableUntil, Instant decidedAt) {}
}
