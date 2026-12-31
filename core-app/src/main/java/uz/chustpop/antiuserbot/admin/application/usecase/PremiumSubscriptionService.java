package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.PremiumSubscriptionRepository;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequest;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequestStatus;
import uz.chustpop.antiuserbot.admin.domain.Subscription;
import uz.chustpop.antiuserbot.admin.domain.SubscriptionStatus;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Single source of truth for Premium / Audit requests and Subscription lifecycle shared by both the
 * Telegram Bot and Web Admin Panel. No fake payment provider is claimed: activation is explicitly
 * confirmed by an authorized OWNER and logged in the append-only audit log.
 */
@Service
public class PremiumSubscriptionService {

    private static final Set<String> ALLOWED_REQUEST_TYPES = Set.of("PREMIUM", "AUDIT");
    private static final Set<String> ALLOWED_PLANS =
            Set.of("FREE", "PREMIUM_MONTHLY", "PREMIUM_QUARTERLY", "CUSTOM_AUDIT");

    private final PremiumSubscriptionRepository repository;
    private final RecordAdminActionUseCase auditUseCase;
    private final AdminNotificationPort notificationPort;
    private final Clock clock;
    private final SlidingWindowRateLimiter submitLimiter;

    public PremiumSubscriptionService(
            PremiumSubscriptionRepository repository,
            RecordAdminActionUseCase auditUseCase,
            AdminNotificationPort notificationPort,
            Clock clock) {
        this.repository = repository;
        this.auditUseCase = auditUseCase;
        this.notificationPort = notificationPort;
        this.clock = clock;
        this.submitLimiter = new SlidingWindowRateLimiter(3, Duration.ofHours(1), clock);
    }

    @Transactional
    public SubmitRequestOutcome submitRequest(
            long requesterTelegramId,
            String requesterUsername,
            String requesterDisplayName,
            UUID monitoredChatId,
            String rawRequestType,
            String rawPlanCode,
            String notes) {
        String requestType = normalizeRequestType(rawRequestType);
        String planCode = normalizePlanCode(rawPlanCode, requestType);

        Optional<PremiumRequest> existingOpen =
                repository.findOpenRequest(requesterTelegramId, requestType);
        if (existingOpen.isPresent()) {
            return new SubmitRequestOutcome(existingOpen.get(), true, false);
        }

        if (!submitLimiter.tryAcquire("prem:" + requesterTelegramId)) {
            return new SubmitRequestOutcome(null, false, true);
        }

        Instant now = clock.instant();
        String sanitizedNotes = sanitizeNote(notes, 500);
        PremiumRequest created =
                new PremiumRequest(
                        UuidV7.generate(clock),
                        requesterTelegramId,
                        cleanHandle(requesterUsername),
                        sanitizeNote(requesterDisplayName, 120),
                        monitoredChatId,
                        requestType,
                        planCode,
                        PremiumRequestStatus.PENDING,
                        sanitizedNotes,
                        null,
                        null,
                        null,
                        now,
                        now,
                        0);
        try {
            repository.insertRequest(created);
        } catch (DuplicateKeyException concurrentDuplicate) {
            PremiumRequest open =
                    repository.findOpenRequest(requesterTelegramId, requestType).orElse(created);
            return new SubmitRequestOutcome(open, true, false);
        }

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("requestId", created.id().toString());
        auditDetails.put("requestType", requestType);
        auditDetails.put("planCode", planCode);
        if (monitoredChatId != null) {
            auditDetails.put("monitoredChatId", monitoredChatId.toString());
        }
        auditUseCase.record(
                new AdminAction(
                        requesterTelegramId,
                        requesterUsername != null ? "@" + requesterUsername : null,
                        "USER",
                        "PREMIUM_REQUEST_CREATED",
                        null,
                        auditDetails));

        return new SubmitRequestOutcome(created, false, false);
    }

    @Transactional(readOnly = true)
    public List<PremiumRequest> listAllRequests(PremiumRequestStatus statusFilter, int limit) {
        return repository.listRequests(statusFilter, limit);
    }

    @Transactional(readOnly = true)
    public List<PremiumRequest> listRequestsForUser(long requesterTelegramId, int limit) {
        return repository.listRequestsByRequester(requesterTelegramId, limit);
    }

    @Transactional(readOnly = true)
    public Optional<PremiumRequest> findRequest(UUID id) {
        return repository.findRequestById(id);
    }

    /**
     * Reviews a request ({@code UNDER_REVIEW}, {@code APPROVED}, {@code REJECTED}, or {@code
     * CANCELLED}). When approved with {@code activateSubscription=true}, creates (or returns
     * existing, idempotently via {@code source_request_id}) an {@code ACTIVE} or {@code
     * PENDING_PAYMENT} subscription.
     */
    @Transactional
    public ReviewOutcome reviewRequest(
            UUID requestId,
            Integer expectedVersion,
            PremiumRequestStatus newStatus,
            Long ownerTelegramId,
            String ownerSubject,
            String reviewNote,
            boolean activateSubscription,
            int durationDays,
            boolean markActiveImmediately) {
        PremiumRequest existing =
                repository
                        .findRequestById(requestId)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Premium request not found: " + requestId));

        if (existing.status() == newStatus && newStatus == PremiumRequestStatus.APPROVED) {
            Subscription existingSub =
                    repository.findSubscriptionBySourceRequestId(requestId).orElse(null);
            return new ReviewOutcome(existing, existingSub, true);
        }

        int versionToUse = expectedVersion != null ? expectedVersion : existing.version();
        Instant now = clock.instant();
        String safeNote = sanitizeNote(reviewNote, 500);
        PremiumRequest updated =
                repository.updateRequestStatus(
                        requestId, versionToUse, newStatus, ownerTelegramId, safeNote, now, now);

        Subscription subscription = null;
        if (newStatus == PremiumRequestStatus.APPROVED && activateSubscription) {
            Optional<Subscription> already =
                    repository.findSubscriptionBySourceRequestId(requestId);
            if (already.isPresent()) {
                subscription = already.get();
            } else {
                int safeDays = Math.clamp(durationDays <= 0 ? 30 : durationDays, 1, 3650);
                SubscriptionStatus subStatus =
                        markActiveImmediately
                                ? SubscriptionStatus.ACTIVE
                                : SubscriptionStatus.PENDING_PAYMENT;
                Instant startsAt = markActiveImmediately ? now : null;
                Instant endsAt = markActiveImmediately ? now.plus(Duration.ofDays(safeDays)) : null;
                Subscription toInsert =
                        new Subscription(
                                UuidV7.generate(clock),
                                existing.monitoredChatId(),
                                existing.requesterTelegramId(),
                                existing.requesterUsername(),
                                existing.id(),
                                existing.planCode(),
                                subStatus,
                                startsAt,
                                endsAt,
                                ownerTelegramId,
                                safeNote,
                                now,
                                now,
                                0);
                try {
                    subscription = repository.insertSubscription(toInsert);
                } catch (DuplicateKeyException concurrent) {
                    subscription =
                            repository
                                    .findSubscriptionBySourceRequestId(requestId)
                                    .orElse(toInsert);
                }
            }
        }

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("requestId", requestId.toString());
        auditDetails.put("newStatus", newStatus.name());
        auditDetails.put("requesterTelegramId", existing.requesterTelegramId());
        if (subscription != null) {
            auditDetails.put("subscriptionId", subscription.id().toString());
            auditDetails.put("subscriptionStatus", subscription.status().name());
        }
        auditUseCase.record(
                new AdminAction(
                        ownerTelegramId,
                        ownerSubject,
                        "OWNER",
                        "PREMIUM_REQUEST_" + newStatus.name(),
                        null,
                        auditDetails));

        notifyRequesterQuietly(updated, subscription);
        return new ReviewOutcome(updated, subscription, false);
    }

    @Transactional(readOnly = true)
    public List<Subscription> listAllSubscriptions(SubscriptionStatus statusFilter, int limit) {
        return repository.listSubscriptions(statusFilter, limit);
    }

    @Transactional(readOnly = true)
    public List<Subscription> listSubscriptionsForUser(long ownerTelegramId, int limit) {
        return repository.listSubscriptionsByOwner(ownerTelegramId, limit);
    }

    @Transactional(readOnly = true)
    public Optional<Subscription> findActiveSubscription(
            long ownerTelegramId, UUID monitoredChatId) {
        return repository.findActiveSubscriptionForOwnerOrChat(
                ownerTelegramId, monitoredChatId, clock.instant());
    }

    @Transactional
    public Subscription createManualSubscription(
            long ownerTelegramId,
            String ownerUsername,
            UUID monitoredChatId,
            String rawPlanCode,
            SubscriptionStatus initialStatus,
            int durationDays,
            Long actorTelegramId,
            String actorSubject,
            String notes) {
        String planCode = normalizePlanCode(rawPlanCode, "PREMIUM");
        Instant now = clock.instant();
        int safeDays = Math.clamp(durationDays <= 0 ? 30 : durationDays, 1, 3650);
        SubscriptionStatus status =
                initialStatus != null ? initialStatus : SubscriptionStatus.ACTIVE;
        Instant startsAt = status == SubscriptionStatus.ACTIVE ? now : null;
        Instant endsAt =
                status == SubscriptionStatus.ACTIVE ? now.plus(Duration.ofDays(safeDays)) : null;
        Subscription sub =
                new Subscription(
                        UuidV7.generate(clock),
                        monitoredChatId,
                        ownerTelegramId,
                        cleanHandle(ownerUsername),
                        null,
                        planCode,
                        status,
                        startsAt,
                        endsAt,
                        actorTelegramId,
                        sanitizeNote(notes, 500),
                        now,
                        now,
                        0);
        repository.insertSubscription(sub);

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("subscriptionId", sub.id().toString());
        auditDetails.put("ownerTelegramId", ownerTelegramId);
        auditDetails.put("planCode", planCode);
        auditDetails.put("status", status.name());
        auditUseCase.record(
                new AdminAction(
                        actorTelegramId,
                        actorSubject,
                        "OWNER",
                        "SUBSCRIPTION_CREATED",
                        null,
                        auditDetails));
        return sub;
    }

    @Transactional
    public Subscription updateSubscription(
            UUID subscriptionId,
            Integer expectedVersion,
            SubscriptionStatus newStatus,
            String rawPlanCode,
            Integer extendDays,
            Long actorTelegramId,
            String actorSubject,
            String notes) {
        Subscription existing =
                repository
                        .findSubscriptionById(subscriptionId)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Subscription not found: " + subscriptionId));
        int versionToUse = expectedVersion != null ? expectedVersion : existing.version();
        Instant now = clock.instant();
        SubscriptionStatus targetStatus = newStatus != null ? newStatus : existing.status();
        String targetPlan =
                rawPlanCode != null && !rawPlanCode.isBlank()
                        ? normalizePlanCode(rawPlanCode, "PREMIUM")
                        : existing.planCode();
        Instant startsAt = existing.startsAt();
        Instant endsAt = existing.endsAt();
        if (targetStatus == SubscriptionStatus.ACTIVE && startsAt == null) {
            startsAt = now;
        }
        if (extendDays != null && extendDays > 0) {
            int safeDays = Math.clamp(extendDays, 1, 3650);
            Instant base = (endsAt != null && endsAt.isAfter(now)) ? endsAt : now;
            endsAt = base.plus(Duration.ofDays(safeDays));
        } else if (targetStatus == SubscriptionStatus.ACTIVE && endsAt == null) {
            endsAt = now.plus(Duration.ofDays(30));
        }
        String mergedNotes = notes != null ? sanitizeNote(notes, 500) : existing.notes();
        Subscription updated =
                repository.updateSubscription(
                        subscriptionId,
                        versionToUse,
                        targetStatus,
                        targetPlan,
                        startsAt,
                        endsAt,
                        actorTelegramId,
                        mergedNotes,
                        now);

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("subscriptionId", subscriptionId.toString());
        auditDetails.put("previousStatus", existing.status().name());
        auditDetails.put("newStatus", updated.status().name());
        auditDetails.put("planCode", updated.planCode());
        auditUseCase.record(
                new AdminAction(
                        actorTelegramId,
                        actorSubject,
                        "OWNER",
                        "SUBSCRIPTION_UPDATED",
                        null,
                        auditDetails));
        return updated;
    }

    @Transactional
    public int expireOverdueSubscriptions() {
        return repository.expireOverdueSubscriptions(clock.instant());
    }

    private void notifyRequesterQuietly(PremiumRequest req, Subscription sub) {
        if (req.status() != PremiumRequestStatus.APPROVED
                && req.status() != PremiumRequestStatus.REJECTED) {
            return;
        }
        String msg;
        if (req.status() == PremiumRequestStatus.APPROVED) {
            if (sub != null && sub.status() == SubscriptionStatus.ACTIVE) {
                msg =
                        "✅ Premium so'rovingiz tasdiqlandi va obunangiz faollashtirildi!\n"
                                + "Tarif: "
                                + req.planCode()
                                + (req.reviewNote() != null && !req.reviewNote().isBlank()
                                        ? "\nIzoh: " + req.reviewNote()
                                        : "");
            } else {
                msg =
                        "✅ So'rovingiz tasdiqlandi! Obunani faollashtirish bo'yicha platforma egasi"
                                + " siz bilan bog'lanadi."
                                + (req.reviewNote() != null && !req.reviewNote().isBlank()
                                        ? "\nIzoh: " + req.reviewNote()
                                        : "");
            }
        } else {
            msg =
                    "ℹ️ Premium/audit so'rovingiz hozircha rad etildi."
                            + (req.reviewNote() != null && !req.reviewNote().isBlank()
                                    ? "\nSabab: " + req.reviewNote()
                                    : "");
        }
        try {
            notificationPort.sendToChat(req.requesterTelegramId(), msg);
        } catch (Exception ignored) {
            // Best-effort user notification; primary DB transaction must not fail.
        }
    }

    private static String normalizeRequestType(String raw) {
        if (raw == null || raw.isBlank()) {
            return "PREMIUM";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_REQUEST_TYPES.contains(upper)) {
            throw new IllegalArgumentException("Unsupported requestType: " + raw);
        }
        return upper;
    }

    private static String normalizePlanCode(String raw, String requestType) {
        if (raw == null || raw.isBlank()) {
            return "AUDIT".equals(requestType) ? "CUSTOM_AUDIT" : "PREMIUM_MONTHLY";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PLANS.contains(upper)) {
            throw new IllegalArgumentException("Unsupported planCode: " + raw);
        }
        return upper;
    }

    private static String cleanHandle(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("@")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    private static String sanitizeNote(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.trim();
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) : cleaned;
    }

    public record SubmitRequestOutcome(
            PremiumRequest request, boolean alreadyOpen, boolean rateLimited) {}

    public record ReviewOutcome(
            PremiumRequest request, Subscription subscription, boolean alreadyProcessed) {}
}
