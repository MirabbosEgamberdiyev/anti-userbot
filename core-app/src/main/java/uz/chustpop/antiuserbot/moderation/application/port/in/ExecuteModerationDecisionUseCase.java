package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.util.UUID;

public interface ExecuteModerationDecisionUseCase {

    DecisionResult execute(ModerationCommand command);

    enum DecisionAction {
        BAN,
        UNBAN,
        MUTE,
        UNMUTE,
        KICK,
        WATCH,
        FALSE_POSITIVE
    }

    record ModerationCommand(
            UUID monitoredChatId,
            long targetTelegramUserId,
            UUID adminAlertId,
            DecisionAction action,
            Integer durationHours,
            Long actorTelegramUserId,
            String actorDisplayName,
            String actorRole,
            String reason,
            boolean verifyTelegramAdmin) {

        public ModerationCommand(
                long targetTelegramUserId,
                UUID adminAlertId,
                DecisionAction action,
                Long actorTelegramUserId,
                String actorDisplayName,
                String actorRole,
                String reason,
                boolean verifyTelegramAdmin) {
            this(
                    null,
                    targetTelegramUserId,
                    adminAlertId,
                    action,
                    null,
                    actorTelegramUserId,
                    actorDisplayName,
                    actorRole,
                    reason,
                    verifyTelegramAdmin);
        }
    }

    record DecisionResult(
            boolean applied,
            boolean alreadyCompleted,
            boolean unauthorized,
            String status,
            String message,
            UUID decisionId) {}
}
