package uz.chustpop.antiuserbot.alerting.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminAlertRepository {

    Optional<StoredAlert> findActiveWindowAlert(UUID memberId, Instant now);

    Optional<StoredAlert> findLatestWatchAlert(UUID memberId, Instant now);

    Optional<StoredAlert> findLatestAlert(UUID memberId);

    Optional<StoredAlert> findById(UUID alertId);

    /** Serializes alert creation for one member until the current transaction ends. */
    void lockMemberAlerts(UUID memberId);

    long countPriorAlertsForMember(UUID memberId, UUID excludeAlertId);

    StoredAlert insertAlert(NewAdminAlert alert);

    void updateAlertContent(
            UUID alertId, String riskLevel, int riskScore, String renderedText, Instant now);

    void markSent(UUID alertId, long adminChatId, long telegramMessageId, Instant now);

    void markResolution(
            UUID alertId,
            String resolutionStatus,
            Instant watchUntil,
            String renderedText,
            Instant now);

    void endWatches(UUID memberId, Instant now);

    /** The next leak of any member starts a new alert, whatever was decided before. */
    void closeAllWindows(Instant now);

    boolean tryAcquireDigestLock();

    List<DigestRow> findDigestCandidatesSince(Instant since);

    record NewAdminAlert(
            UUID id,
            UUID memberId,
            long alertWindow,
            Instant windowExpiresAt,
            String riskLevel,
            int riskScore,
            long adminChatId,
            String renderedText,
            Instant now) {}

    record StoredAlert(
            UUID id,
            UUID memberId,
            long alertWindow,
            Instant windowExpiresAt,
            String riskLevel,
            int riskScore,
            long adminChatId,
            Long telegramMessageId,
            String deliveryStatus,
            String resolutionStatus,
            Instant watchUntil,
            String renderedText,
            Instant createdAt,
            Instant updatedAt) {}

    record DigestRow(
            long telegramUserId,
            String currentUsername,
            String riskLevel,
            int riskScore,
            String explanation) {}
}
