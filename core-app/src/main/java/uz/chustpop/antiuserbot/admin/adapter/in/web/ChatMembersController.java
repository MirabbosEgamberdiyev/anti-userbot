package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter.Reservation;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter.State;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AuthorizedChat;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberDetail;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort.ModerationDecisionView;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberPage;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberSummary;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.MemberDirectoryFilter;
import uz.chustpop.antiuserbot.monitoring.domain.MemberNote;

/**
 * Tenant-scoped member directory, notes, whitelist, single moderation (BAN/UNBAN/MUTE/UNMUTE/KICK/
 * WATCH/FALSE_POSITIVE), and bulk moderation REST API.
 */
@RestController
@RequestMapping("/api/v1/chats/{chatId}/members")
public class ChatMembersController {

    private final ChatAccessAuthorizationService authorizationService;
    private final MemberDirectoryQueryPort memberDirectoryPort;
    private final DetectionQueryPort detectionQueryPort;
    private final ModerationHistoryQueryPort moderationHistoryQueryPort;
    private final ExecuteModerationDecisionUseCase moderationUseCase;
    private final ManageWhitelistUseCase whitelistUseCase;
    private final ApiIdempotencyPersistenceAdapter idempotencyStore;
    private final ObjectMapper objectMapper;

    public ChatMembersController(
            ChatAccessAuthorizationService authorizationService,
            MemberDirectoryQueryPort memberDirectoryPort,
            DetectionQueryPort detectionQueryPort,
            ModerationHistoryQueryPort moderationHistoryQueryPort,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ManageWhitelistUseCase whitelistUseCase,
            ApiIdempotencyPersistenceAdapter idempotencyStore,
            ObjectMapper objectMapper) {
        this.authorizationService = authorizationService;
        this.memberDirectoryPort = memberDirectoryPort;
        this.detectionQueryPort = detectionQueryPort;
        this.moderationHistoryQueryPort = moderationHistoryQueryPort;
        this.moderationUseCase = moderationUseCase;
        this.whitelistUseCase = whitelistUseCase;
        this.idempotencyStore = idempotencyStore;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public ChatMemberPage listMembers(
            @PathVariable UUID chatId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) Boolean whitelisted,
            @RequestParam(required = false) Integer joinedWithinHours,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "25") int limit,
            @AuthenticationPrincipal Jwt jwt) {
        authorizationService.requireReadAccess(
                chatId,
                JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                JwtPrincipalClaims.telegramUserId(jwt));
        return memberDirectoryPort.listMembers(
                new MemberDirectoryFilter(
                        chatId,
                        status,
                        riskLevel,
                        whitelisted,
                        joinedWithinHours,
                        q,
                        cursor,
                        limit));
    }

    @GetMapping("/{telegramUserId}")
    public ResponseEntity<ChatMemberDetailResponse> getMemberDetail(
            @PathVariable UUID chatId,
            @PathVariable long telegramUserId,
            @AuthenticationPrincipal Jwt jwt) {
        authorizationService.requireReadAccess(
                chatId,
                JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                JwtPrincipalClaims.telegramUserId(jwt));
        Optional<ChatMemberSummary> summaryOpt =
                memberDirectoryPort.findMemberInChat(chatId, telegramUserId);
        if (summaryOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        ChatMemberSummary summary = summaryOpt.get();
        SuspiciousMemberDetail detail =
                detectionQueryPort.getMemberDetailForChat(chatId, telegramUserId).orElse(null);
        List<ModerationDecisionView> decisions =
                moderationHistoryQueryPort.findDecisionsForMember(summary.memberId());
        List<MemberNote> notes = memberDirectoryPort.listNotes(chatId, summary.memberId(), 50);
        return ResponseEntity.ok(new ChatMemberDetailResponse(summary, detail, decisions, notes));
    }

    @PostMapping("/{telegramUserId}/decisions")
    public ResponseEntity<DecisionResult> applyDecision(
            @PathVariable UUID chatId,
            @PathVariable long telegramUserId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ChatModerationDecisionRequest request) {
        AuthorizedChat auth =
                authorizationService.requireWriteAccess(
                        chatId,
                        JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                        JwtPrincipalClaims.telegramUserId(jwt));
        String path = "/api/v1/chats/" + chatId + "/members/" + telegramUserId + "/decisions";
        InvalidIdempotencyKeyException.requireValid(idempotencyKey);
        Reservation reservation =
                idempotencyStore.reserve(
                        idempotencyKey, "POST", path, jwt != null ? jwt.getSubject() : null);
        if (reservation.state() == State.COMPLETED) {
            return ResponseEntity.status(reservation.cached().status())
                    .body(deserialize(reservation.cached().bodyJson(), DecisionResult.class));
        }
        if (reservation.state() == State.IN_PROGRESS) {
            throw new IdempotencyInProgressException();
        }

        Long actorId = JwtPrincipalClaims.telegramUserId(jwt);
        String actorName = JwtPrincipalClaims.actorName(jwt, "api-admin");

        DecisionResult result;
        try {
            result =
                    moderationUseCase.execute(
                            new ModerationCommand(
                                    chatId,
                                    telegramUserId,
                                    request.adminAlertId(),
                                    request.decision(),
                                    request.durationHours(),
                                    actorId,
                                    actorName,
                                    auth.effectiveRole(),
                                    request.reason(),
                                    false));
        } catch (RuntimeException ex) {
            idempotencyStore.release(reservation);
            throw ex;
        }
        HttpStatus status = AdminSuspiciousMembersController.statusFor(result);
        if (status.is2xxSuccessful()) {
            idempotencyStore.complete(reservation, status.value(), result);
        } else {
            idempotencyStore.release(reservation);
        }
        return ResponseEntity.status(status).body(result);
    }

    @PostMapping("/bulk-decisions")
    public ResponseEntity<BulkDecisionResponse> applyBulkDecision(
            @PathVariable UUID chatId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody BulkModerationDecisionRequest request) {
        AuthorizedChat auth =
                authorizationService.requireWriteAccess(
                        chatId,
                        JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                        JwtPrincipalClaims.telegramUserId(jwt));
        String path = "/api/v1/chats/" + chatId + "/members/bulk-decisions";
        InvalidIdempotencyKeyException.requireValid(idempotencyKey);
        Reservation reservation =
                idempotencyStore.reserve(
                        idempotencyKey, "POST", path, jwt != null ? jwt.getSubject() : null);
        if (reservation.state() == State.COMPLETED) {
            return ResponseEntity.status(reservation.cached().status())
                    .body(deserialize(reservation.cached().bodyJson(), BulkDecisionResponse.class));
        }
        if (reservation.state() == State.IN_PROGRESS) {
            throw new IdempotencyInProgressException();
        }

        Long actorId = JwtPrincipalClaims.telegramUserId(jwt);
        String actorName = JwtPrincipalClaims.actorName(jwt, "api-admin");
        List<BulkItemResult> results = new ArrayList<>();
        int succeeded = 0;
        int failed = 0;
        try {
            for (Long targetId : request.telegramUserIds()) {
                if (targetId == null) {
                    continue;
                }
                try {
                    DecisionResult res =
                            moderationUseCase.execute(
                                    new ModerationCommand(
                                            chatId,
                                            targetId,
                                            null,
                                            request.decision(),
                                            request.durationHours(),
                                            actorId,
                                            actorName,
                                            auth.effectiveRole(),
                                            request.reason(),
                                            false));
                    if (res.applied() || res.alreadyCompleted()) {
                        succeeded++;
                    } else {
                        failed++;
                    }
                    results.add(
                            new BulkItemResult(
                                    targetId,
                                    res.applied(),
                                    res.status(),
                                    res.message(),
                                    res.decisionId()));
                } catch (RuntimeException ex) {
                    failed++;
                    results.add(
                            new BulkItemResult(targetId, false, "ERROR", ex.getMessage(), null));
                }
            }
        } catch (RuntimeException ex) {
            idempotencyStore.release(reservation);
            throw ex;
        }
        BulkDecisionResponse response =
                new BulkDecisionResponse(results.size(), succeeded, failed, results);
        idempotencyStore.complete(reservation, HttpStatus.OK.value(), response);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/{telegramUserId}/notes")
    public ResponseEntity<MemberNote> addNote(
            @PathVariable UUID chatId,
            @PathVariable long telegramUserId,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateNoteRequest request) {
        authorizationService.requireWriteAccess(
                chatId,
                JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                JwtPrincipalClaims.telegramUserId(jwt));
        MemberNote created =
                memberDirectoryPort.addNote(
                        chatId,
                        telegramUserId,
                        JwtPrincipalClaims.telegramUserId(jwt),
                        JwtPrincipalClaims.actorName(jwt, "admin"),
                        request.noteText());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/{telegramUserId}/whitelist")
    public ResponseEntity<WhitelistResponse> addWhitelist(
            @PathVariable UUID chatId,
            @PathVariable long telegramUserId,
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody(required = false) WhitelistRequest request) {
        authorizationService.requireWriteAccess(
                chatId,
                JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                JwtPrincipalClaims.telegramUserId(jwt));
        boolean added =
                whitelistUseCase.addToWhitelistForChat(
                        chatId,
                        telegramUserId,
                        JwtPrincipalClaims.telegramUserId(jwt),
                        JwtPrincipalClaims.actorName(jwt, "admin"),
                        request != null ? request.reason() : "Web panel whitelist");
        return added
                ? ResponseEntity.ok(new WhitelistResponse(true))
                : ResponseEntity.notFound().build();
    }

    @DeleteMapping("/{telegramUserId}/whitelist")
    public ResponseEntity<WhitelistResponse> removeWhitelist(
            @PathVariable UUID chatId,
            @PathVariable long telegramUserId,
            @AuthenticationPrincipal Jwt jwt) {
        authorizationService.requireWriteAccess(
                chatId,
                JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                JwtPrincipalClaims.telegramUserId(jwt));
        boolean removed =
                whitelistUseCase.removeFromWhitelistForChat(
                        chatId,
                        telegramUserId,
                        JwtPrincipalClaims.telegramUserId(jwt),
                        JwtPrincipalClaims.actorName(jwt, "admin"));
        return ResponseEntity.ok(new WhitelistResponse(!removed));
    }

    private <T> T deserialize(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize cached response", e);
        }
    }

    public record ChatModerationDecisionRequest(
            @NotNull DecisionAction decision,
            UUID adminAlertId,
            Integer durationHours,
            String reason) {}

    public record BulkModerationDecisionRequest(
            @NotEmpty @Size(max = 50) List<Long> telegramUserIds,
            @NotNull DecisionAction decision,
            Integer durationHours,
            String reason) {}

    public record BulkItemResult(
            long telegramUserId, boolean applied, String status, String message, UUID decisionId) {}

    public record BulkDecisionResponse(
            int total, int succeeded, int failed, List<BulkItemResult> results) {}

    public record CreateNoteRequest(@NotBlank @Size(max = 500) String noteText) {}

    public record WhitelistRequest(String reason) {}

    public record WhitelistResponse(boolean whitelisted) {}

    public record ChatMemberDetailResponse(
            ChatMemberSummary member,
            SuspiciousMemberDetail account,
            List<ModerationDecisionView> decisions,
            List<MemberNote> notes) {}
}
