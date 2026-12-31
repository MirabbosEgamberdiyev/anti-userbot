package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.PremiumSubscriptionService;
import uz.chustpop.antiuserbot.admin.application.usecase.PremiumSubscriptionService.ReviewOutcome;
import uz.chustpop.antiuserbot.admin.application.usecase.PremiumSubscriptionService.SubmitRequestOutcome;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequest;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequestStatus;
import uz.chustpop.antiuserbot.admin.domain.Subscription;
import uz.chustpop.antiuserbot.admin.domain.SubscriptionStatus;

/**
 * REST API for persisted Premium/Audit requests and manual OWNER-approved Subscription lifecycle.
 * Strictly enforces OWNER-only review/activation and self-scoped visibility for clients.
 */
@RestController
@RequestMapping("/api/v1/premium")
public class AdminPremiumController {

    private final PremiumSubscriptionService premiumService;
    private final ChatAccessAuthorizationService authorizationService;

    public AdminPremiumController(
            PremiumSubscriptionService premiumService,
            ChatAccessAuthorizationService authorizationService) {
        this.premiumService = premiumService;
        this.authorizationService = authorizationService;
    }

    @GetMapping("/requests")
    public List<PremiumRequest> listRequests(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit,
            @AuthenticationPrincipal Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if ("OWNER".equalsIgnoreCase(role)) {
            PremiumRequestStatus filter =
                    status != null && !status.isBlank()
                            ? PremiumRequestStatus.fromString(status)
                            : null;
            return premiumService.listAllRequests(filter, limit);
        }
        if (tgId == null) {
            return List.of();
        }
        return premiumService.listRequestsForUser(tgId, limit);
    }

    @PostMapping("/requests")
    public ResponseEntity<SubmitPremiumRequestResponse> submitRequest(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreatePremiumRequestBody body) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if (tgId == null) {
            throw new AccessDeniedException("Telegram identity is required to submit a request");
        }
        if (body.monitoredChatId() != null) {
            authorizationService.requireReadAccess(body.monitoredChatId(), role, tgId);
        }
        String displayName = JwtPrincipalClaims.actorName(jwt, "user-" + tgId);
        String username =
                jwt != null && jwt.getClaimAsString("username") != null
                        ? jwt.getClaimAsString("username")
                        : null;
        SubmitRequestOutcome outcome =
                premiumService.submitRequest(
                        tgId,
                        username,
                        displayName,
                        body.monitoredChatId(),
                        body.requestType(),
                        body.planCode(),
                        body.notes());
        if (outcome.rateLimited()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "3600")
                    .body(new SubmitPremiumRequestResponse(null, false, true));
        }
        HttpStatus status = outcome.alreadyOpen() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .eTag("\"" + outcome.request().version() + "\"")
                .body(
                        new SubmitPremiumRequestResponse(
                                outcome.request(), outcome.alreadyOpen(), false));
    }

    @PostMapping("/requests/{id}/review")
    public ResponseEntity<ReviewOutcome> reviewRequest(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ReviewPremiumRequestBody body) {
        requireOwnerRole(jwt);
        Integer expectedVersion = parseIfMatchVersion(ifMatch);
        PremiumRequestStatus newStatus = PremiumRequestStatus.fromString(body.status());
        boolean activate = Boolean.TRUE.equals(body.activateSubscription());
        int durationDays = body.durationDays() != null ? body.durationDays() : 30;
        boolean activeNow = body.markActiveImmediately() == null || body.markActiveImmediately();

        ReviewOutcome outcome =
                premiumService.reviewRequest(
                        id,
                        expectedVersion,
                        newStatus,
                        JwtPrincipalClaims.telegramUserId(jwt),
                        jwt != null ? jwt.getSubject() : null,
                        body.reviewNote(),
                        activate,
                        durationDays,
                        activeNow);
        return ResponseEntity.ok().eTag("\"" + outcome.request().version() + "\"").body(outcome);
    }

    @GetMapping("/subscriptions")
    public List<Subscription> listSubscriptions(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit,
            @AuthenticationPrincipal Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if ("OWNER".equalsIgnoreCase(role)) {
            SubscriptionStatus filter =
                    status != null && !status.isBlank()
                            ? SubscriptionStatus.fromString(status)
                            : null;
            return premiumService.listAllSubscriptions(filter, limit);
        }
        if (tgId == null) {
            return List.of();
        }
        return premiumService.listSubscriptionsForUser(tgId, limit);
    }

    @PostMapping("/subscriptions")
    public ResponseEntity<Subscription> createSubscription(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateSubscriptionBody body) {
        requireOwnerRole(jwt);
        SubscriptionStatus status =
                body.status() != null && !body.status().isBlank()
                        ? SubscriptionStatus.fromString(body.status())
                        : SubscriptionStatus.ACTIVE;
        int durationDays = body.durationDays() != null ? body.durationDays() : 30;
        Subscription created =
                premiumService.createManualSubscription(
                        body.ownerTelegramId(),
                        body.ownerUsername(),
                        body.monitoredChatId(),
                        body.planCode(),
                        status,
                        durationDays,
                        JwtPrincipalClaims.telegramUserId(jwt),
                        jwt != null ? jwt.getSubject() : null,
                        body.notes());
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created);
    }

    @PatchMapping("/subscriptions/{id}")
    public ResponseEntity<Subscription> updateSubscription(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateSubscriptionBody body) {
        requireOwnerRole(jwt);
        Integer expectedVersion = parseIfMatchVersion(ifMatch);
        SubscriptionStatus status =
                body.status() != null && !body.status().isBlank()
                        ? SubscriptionStatus.fromString(body.status())
                        : null;
        Subscription updated =
                premiumService.updateSubscription(
                        id,
                        expectedVersion,
                        status,
                        body.planCode(),
                        body.extendDays(),
                        JwtPrincipalClaims.telegramUserId(jwt),
                        jwt != null ? jwt.getSubject() : null,
                        body.notes());
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").body(updated);
    }

    private static void requireOwnerRole(Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        if (!"OWNER".equalsIgnoreCase(role)) {
            throw new AccessDeniedException("OWNER role required");
        }
    }

    private static Integer parseIfMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String cleaned = ifMatch.trim();
        if (cleaned.startsWith("W/")) {
            cleaned = cleaned.substring(2).trim();
        }
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        try {
            return Integer.parseInt(cleaned);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid If-Match ETag header: " + ifMatch);
        }
    }

    public record CreatePremiumRequestBody(
            UUID monitoredChatId,
            @NotBlank String requestType,
            String planCode,
            @Size(max = 500) String notes) {}

    public record SubmitPremiumRequestResponse(
            PremiumRequest request, boolean alreadyOpen, boolean rateLimited) {}

    public record ReviewPremiumRequestBody(
            @NotBlank String status,
            @Size(max = 500) String reviewNote,
            Boolean activateSubscription,
            @Min(1) @Max(3650) Integer durationDays,
            Boolean markActiveImmediately) {}

    public record CreateSubscriptionBody(
            @NotNull Long ownerTelegramId,
            @Size(max = 64) String ownerUsername,
            UUID monitoredChatId,
            String planCode,
            String status,
            @Min(1) @Max(3650) Integer durationDays,
            @Size(max = 500) String notes) {}

    public record UpdateSubscriptionBody(
            String status,
            String planCode,
            @Min(1) @Max(3650) Integer extendDays,
            @Size(max = 500) String notes) {}
}
