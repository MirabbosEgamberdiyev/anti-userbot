package uz.chustpop.antiuserbot.alerting.application.port.in;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AlertUpdatePort {

    Optional<AlertTarget> findById(UUID alertId);

    Optional<UUID> findOpenAlertIdForMember(UUID memberId);

    Optional<UUID> findBannedAlertIdForMember(UUID memberId);

    /** The latest alert even when its window is over, because a mute outlasts the window. */
    Optional<UUID> findWatchableAlertIdForMember(UUID memberId);

    void markBannedAndEditMessage(
            UUID alertId, String adminDisplay, Instant decidedAt, boolean includeUnbanButton);

    void markUnbannedAndEditMessage(UUID alertId, String adminDisplay, Instant decidedAt);

    void markResolutionAndEditMessage(
            UUID alertId, String resolutionStatus, Instant watchUntil, String footerLine);

    /** The member's alert in the current window, whatever was decided about it before a ban. */
    Optional<UUID> findAlertToBanForMember(UUID memberId);

    /** Ends "watch" mutes: the member was cleared, so the next leak must be announced. */
    void endWatches(UUID memberId);

    void sendAdminNotice(String messageText);

    /** Kept until delivered, however long Telegram is unreachable or rejects the token or chat. */
    void sendAdminWarning(String messageText);

    record AlertTarget(
            UUID alertId,
            UUID memberId,
            long adminChatId,
            Long telegramMessageId,
            String riskLevel,
            String resolutionStatus,
            String renderedText,
            Instant createdAt,
            Instant actionableSince) {}
}
