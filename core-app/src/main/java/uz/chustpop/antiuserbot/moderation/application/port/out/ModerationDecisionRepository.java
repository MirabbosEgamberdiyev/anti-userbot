package uz.chustpop.antiuserbot.moderation.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort.ModerationDecisionView;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;

public interface ModerationDecisionRepository {

    List<ModerationDecisionView> findDecisionsForMember(UUID memberId);

    /** Reserves the member's single active-ban slot until Telegram has answered. */
    boolean tryClaimBan(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant unbanAvailableUntil,
            Instant decidedAt,
            Instant pendingUntil);

    /** Turns the claim into a ban in force; false when another attempt took the claim over. */
    boolean confirmBan(UUID id, Instant decidedAt);

    /** Removes a claim whose ban Telegram refused or that nobody finished. */
    void releaseBanClaim(UUID id);

    /** Bans stay on record but no longer count as in force. */
    void endAllActiveBans(Instant now);

    /** Marks the ban as being lifted by the bot; false when that is already under way. */
    boolean tryClaimUnban(UUID banId, Instant now, Instant pendingUntil);

    /** The unban failed, the ban stays in force. */
    void releaseUnbanClaim(UUID banId);

    /** Keeps a claim whose outcome is unknown but lets the next attempt take it over at once. */
    void abandonBanClaim(UUID id, Instant now);

    Optional<ActiveBanRecord> findActiveBan(UUID memberId);

    /** False when the ban was already lifted; nothing is recorded then. */
    boolean deactivateActiveBanAndRecordUnban(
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

    default void insertNonBanDecision(
            UUID id,
            UUID memberId,
            UUID adminAlertId,
            DecisionType decisionType,
            Integer durationHours,
            Long decidedByTelegramId,
            String decidedByActor,
            String reason,
            Instant decidedAt) {
        insertNonBanDecision(
                id,
                memberId,
                adminAlertId,
                decisionType,
                decidedByTelegramId,
                decidedByActor,
                reason,
                decidedAt);
    }

    /** {@code pendingUntil} is null once Telegram has confirmed the ban. */
    record ActiveBanRecord(
            UUID decisionId,
            Instant unbanAvailableUntil,
            Instant decidedAt,
            Instant pendingUntil,
            Instant unbanPendingUntil) {

        public boolean pending() {
            return pendingUntil != null;
        }

        public boolean beingLifted(Instant now) {
            return unbanPendingUntil != null && unbanPendingUntil.isAfter(now);
        }

        public boolean abandoned(Instant now) {
            return pending() && !pendingUntil.isAfter(now);
        }
    }
}
