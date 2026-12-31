package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequest;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequestStatus;
import uz.chustpop.antiuserbot.admin.domain.Subscription;
import uz.chustpop.antiuserbot.admin.domain.SubscriptionStatus;

public interface PremiumSubscriptionRepository {

    Optional<PremiumRequest> findRequestById(UUID id);

    Optional<PremiumRequest> findOpenRequest(long requesterTelegramId, String requestType);

    List<PremiumRequest> listRequests(PremiumRequestStatus statusFilter, int limit);

    List<PremiumRequest> listRequestsByRequester(long requesterTelegramId, int limit);

    PremiumRequest insertRequest(PremiumRequest request);

    PremiumRequest updateRequestStatus(
            UUID id,
            int expectedVersion,
            PremiumRequestStatus newStatus,
            Long reviewedByTelegramId,
            String reviewNote,
            Instant reviewedAt,
            Instant updatedAt);

    Optional<Subscription> findSubscriptionById(UUID id);

    Optional<Subscription> findSubscriptionBySourceRequestId(UUID sourceRequestId);

    List<Subscription> listSubscriptions(SubscriptionStatus statusFilter, int limit);

    List<Subscription> listSubscriptionsByOwner(long ownerTelegramId, int limit);

    Optional<Subscription> findActiveSubscriptionForOwnerOrChat(
            long ownerTelegramId, UUID monitoredChatId, Instant now);

    Subscription insertSubscription(Subscription subscription);

    Subscription updateSubscription(
            UUID id,
            int expectedVersion,
            SubscriptionStatus newStatus,
            String planCode,
            Instant startsAt,
            Instant endsAt,
            Long activatedByTelegramId,
            String notes,
            Instant updatedAt);

    int expireOverdueSubscriptions(Instant now);
}
