package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.time.Instant;
import java.util.UUID;

/** Keeps the stored ban in step with bans that a group owner lifts in the Telegram client. */
public interface ReconcileManualUnbanUseCase {

    /**
     * Telegram reported the member as not banned at {@code seenAt}. Closes an older active ban and
     * reopens the member for alerts; does nothing when there is none.
     */
    void handleMemberSeenOutsideBan(UUID memberId, Instant seenAt);

    /** Another group is watched: who was banned in the previous one is not banned in it. */
    void handleWatchedGroupChanged(Instant changedAt);
}
