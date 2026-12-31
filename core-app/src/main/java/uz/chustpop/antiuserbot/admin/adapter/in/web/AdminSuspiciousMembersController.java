package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AccessibleChat;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberDetail;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort.ModerationDecisionView;

@RestController
@RequestMapping("/api/v1/suspicious-members")
public class AdminSuspiciousMembersController {

    private final DetectionQueryPort detectionQueryPort;
    private final ModerationHistoryQueryPort moderationHistoryQueryPort;
    private final ExecuteModerationDecisionUseCase moderationUseCase;
    private final ChatAccessAuthorizationService authorizationService;
    private final ApiIdempotencyPersistenceAdapter idempotencyStore;
    private final ObjectMapper objectMapper;

    public AdminSuspiciousMembersController(
            DetectionQueryPort detectionQueryPort,
            ModerationHistoryQueryPort moderationHistoryQueryPort,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ChatAccessAuthorizationService authorizationService,
            ApiIdempotencyPersistenceAdapter idempotencyStore,
            ObjectMapper objectMapper) {
        this.detectionQueryPort = detectionQueryPort;
        this.moderationHistoryQueryPort = moderationHistoryQueryPort;
        this.moderationUseCase = moderationUseCase;
        this.authorizationService = authorizationService;
        this.idempotencyStore = idempotencyStore;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public SuspiciousMemberPage listSuspiciousMembers(
            @RequestParam(required = false) UUID chatId,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            @AuthenticationPrincipal Jwt jwt) {
        UUID scopedChat = resolveReadableChat(chatId, jwt);
        return scopedChat != null
                ? detectionQueryPort.listSuspiciousMembersForChat(scopedChat, level, cursor, limit)
                : detectionQueryPort.listSuspiciousMembers(level, cursor, limit);
    }

    @GetMapping("/{telegramUserId}")
    public ResponseEntity<MemberFullDetailResponse> getMemberDetail(
            @PathVariable long telegramUserId,
            @RequestParam(required = false) UUID chatId,
            @AuthenticationPrincipal Jwt jwt) {
        UUID scopedChat = resolveReadableChat(chatId, jwt);
        Optional<SuspiciousMemberDetail> detailOpt =
                scopedChat != null
                        ? detectionQueryPort.getMemberDetailForChat(scopedChat, telegramUserId)
                        : detectionQueryPort.getMemberDetail(telegramUserId);
        if (detailOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        SuspiciousMemberDetail detail = detailOpt.get();
        List<ModerationDecisionView> decisions =
                moderationHistoryQueryPort.findDecisionsForMember(detail.memberId());
        return ResponseEntity.ok(new MemberFullDetailResponse(detail, decisions));
    }

    @PostMapping("/{telegramUserId}/decisions")
    public ResponseEntity<DecisionResult> applyDecision(
            @PathVariable long telegramUserId,
            @RequestParam(required = false) UUID chatId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ModerationDecisionRequest request) {
        UUID scopedChat = resolveWritableChat(chatId, jwt);
        String path =
                "/api/v1/suspicious-members/"
                        + telegramUserId
                        + "/decisions"
                        + (scopedChat != null ? "?chatId=" + scopedChat : "");
        InvalidIdempotencyKeyException.requireValid(idempotencyKey);
        Reservation reservation =
                idempotencyStore.reserve(
                        idempotencyKey, "POST", path, jwt != null ? jwt.getSubject() : null);
        if (reservation.state() == State.COMPLETED) {
            return ResponseEntity.status(reservation.cached().status())
                    .body(deserialize(reservation.cached().bodyJson()));
        }
        if (reservation.state() == State.IN_PROGRESS) {
            throw new IdempotencyInProgressException();
        }

        Long actorTelegramId = extractTelegramUserIdClaim(jwt);
        String actorName = jwt != null && jwt.getSubject() != null ? jwt.getSubject() : "api-admin";
        String actorRole = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        boolean verifyTgAdmin =
                actorTelegramId != null && authorizationService.isGlobalRole(actorRole);

        DecisionResult result;
        try {
            result =
                    moderationUseCase.execute(
                            new ModerationCommand(
                                    scopedChat,
                                    telegramUserId,
                                    request.adminAlertId(),
                                    request.decision(),
                                    request.durationHours(),
                                    actorTelegramId,
                                    actorName,
                                    actorRole,
                                    request.reason(),
                                    verifyTgAdmin));
        } catch (RuntimeException ex) {
            idempotencyStore.release(reservation);
            throw ex;
        }

        HttpStatus status = statusFor(result);
        if (status.is2xxSuccessful()) {
            idempotencyStore.complete(reservation, status.value(), result);
        } else {
            idempotencyStore.release(reservation);
        }
        return ResponseEntity.status(status).body(result);
    }

    private UUID resolveReadableChat(UUID chatId, Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if (chatId != null) {
            authorizationService.requireReadAccess(chatId, role, tgId);
            return chatId;
        }
        if (authorizationService.isGlobalRole(role)) {
            return null;
        }
        List<AccessibleChat> accessible = authorizationService.listAccessibleChats(role, tgId);
        if (accessible.isEmpty()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "No active chat access");
        }
        return accessible.getFirst().chat().id();
    }

    private UUID resolveWritableChat(UUID chatId, Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if (chatId != null) {
            authorizationService.requireWriteAccess(chatId, role, tgId);
            return chatId;
        }
        if (authorizationService.isGlobalRole(role)) {
            return null;
        }
        List<AccessibleChat> accessible = authorizationService.listAccessibleChats(role, tgId);
        if (accessible.isEmpty()) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "No active chat access");
        }
        UUID first = accessible.getFirst().chat().id();
        authorizationService.requireWriteAccess(first, role, tgId);
        return first;
    }

    static HttpStatus statusFor(DecisionResult result) {
        if (result.applied() || result.alreadyCompleted()) {
            return HttpStatus.OK;
        }
        if (result.unauthorized()) {
            return HttpStatus.FORBIDDEN;
        }
        if ("TELEGRAM_ERROR".equals(result.status())) {
            return HttpStatus.BAD_GATEWAY;
        }
        return HttpStatus.CONFLICT;
    }

    private static Long extractTelegramUserIdClaim(Jwt jwt) {
        if (jwt == null) {
            return null;
        }
        Object claim = jwt.getClaims().get("telegram_user_id");
        if (claim instanceof Number number) {
            return number.longValue();
        }
        if (claim instanceof String str && !str.isBlank()) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private DecisionResult deserialize(String json) {
        try {
            return objectMapper.readValue(json, DecisionResult.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize cached decision", e);
        }
    }

    public record ModerationDecisionRequest(
            @NotNull DecisionAction decision,
            UUID adminAlertId,
            Integer durationHours,
            String reason) {}

    public record MemberFullDetailResponse(
            SuspiciousMemberDetail account, List<ModerationDecisionView> decisions) {}
}
