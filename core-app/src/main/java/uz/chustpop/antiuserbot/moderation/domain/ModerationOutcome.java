package uz.chustpop.antiuserbot.moderation.domain;

import java.util.UUID;

public sealed interface ModerationOutcome {

    record Applied(UUID decisionId, DecisionType decisionType, String message)
            implements ModerationOutcome {}

    record AlreadyBanned(String message) implements ModerationOutcome {}

    record NotBanned(String message) implements ModerationOutcome {}

    record UnbanWindowExpired(String message) implements ModerationOutcome {}

    record MemberNotActive(String message) implements ModerationOutcome {}

    record RejectedNotAuthorized(String message) implements ModerationOutcome {}
}
