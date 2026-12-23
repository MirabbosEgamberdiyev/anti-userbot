package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ModerationHistoryQueryPort {

    List<ModerationDecisionView> findDecisionsForMember(UUID memberId);

    record ModerationDecisionView(
            UUID id,
            String decisionType,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            boolean activeBan,
            Instant decidedAt) {}
}
