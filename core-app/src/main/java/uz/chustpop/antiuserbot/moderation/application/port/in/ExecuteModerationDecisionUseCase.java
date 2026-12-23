package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.util.UUID;

public interface ExecuteModerationDecisionUseCase {

    DecisionResult execute(ModerationCommand command);

    enum DecisionAction {
        BAN,
        UNBAN,
        WATCH,
        FALSE_POSITIVE
    }

    record ModerationCommand(
            long targetTelegramUserId,
            UUID adminAlertId,
            DecisionAction action,
            Long actorTelegramUserId,
            String actorDisplayName,
            String actorRole,
            String reason,
            boolean verifyTelegramAdmin) {}

    record DecisionResult(
            boolean applied,
            boolean alreadyCompleted,
            boolean unauthorized,
            String status,
            String message,
            UUID decisionId) {}
}
