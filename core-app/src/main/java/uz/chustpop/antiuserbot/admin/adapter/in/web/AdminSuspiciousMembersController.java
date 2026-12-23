package uz.chustpop.antiuserbot.admin.adapter.in.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter.Reservation;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter.State;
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
    private final ApiIdempotencyPersistenceAdapter idempotencyStore;
    private final ObjectMapper objectMapper;

    public AdminSuspiciousMembersController(
            DetectionQueryPort detectionQueryPort,
            ModerationHistoryQueryPort moderationHistoryQueryPort,
            ExecuteModerationDecisionUseCase moderationUseCase,
            ApiIdempotencyPersistenceAdapter idempotencyStore,
            ObjectMapper objectMapper) {
        this.detectionQueryPort = detectionQueryPort;
        this.moderationHistoryQueryPort = moderationHistoryQueryPort;
        this.moderationUseCase = moderationUseCase;
        this.idempotencyStore = idempotencyStore;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public SuspiciousMemberPage listSuspiciousMembers(
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return detectionQueryPort.listSuspiciousMembers(level, cursor, limit);
    }

    @GetMapping("/{telegramUserId}")
    public ResponseEntity<MemberFullDetailResponse> getMemberDetail(
            @PathVariable long telegramUserId) {
        Optional<SuspiciousMemberDetail> detailOpt =
                detectionQueryPort.getMemberDetail(telegramUserId);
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
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ModerationDecisionRequest request) {
        String path = "/api/v1/suspicious-members/" + telegramUserId + "/decisions";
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
        String actorRole = JwtPrincipalClaims.highestRole(jwt, "ADMIN");

        DecisionResult result;
        try {
            result =
                    moderationUseCase.execute(
                            new ModerationCommand(
                                    telegramUserId,
                                    request.adminAlertId(),
                                    request.decision(),
                                    actorTelegramId,
                                    actorName,
                                    actorRole,
                                    request.reason(),
                                    actorTelegramId != null));
        } catch (RuntimeException ex) {
            idempotencyStore.release(reservation);
            throw ex;
        }

        HttpStatus status = statusFor(result);
        if (status.is2xxSuccessful()) {
            idempotencyStore.complete(reservation, status.value(), result);
        } else {
            // A decision that could not be applied (member left, Telegram error, ...) is not
            // cached, so the same request can be retried once the cause is fixed.
            idempotencyStore.release(reservation);
        }
        return ResponseEntity.status(status).body(result);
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
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize cached decision", e);
        }
    }

    public record ModerationDecisionRequest(
            @NotNull DecisionAction decision, UUID adminAlertId, String reason) {}

    public record MemberFullDetailResponse(
            SuspiciousMemberDetail account, List<ModerationDecisionView> decisions) {}
}
