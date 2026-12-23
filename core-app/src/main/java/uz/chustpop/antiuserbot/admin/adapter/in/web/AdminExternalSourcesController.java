package uz.chustpop.antiuserbot.admin.adapter.in.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter.Reservation;
import uz.chustpop.antiuserbot.admin.adapter.out.persistence.ApiIdempotencyPersistenceAdapter.State;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;

@RestController
@RequestMapping("/api/v1/external-sources")
public class AdminExternalSourcesController {

    private final ManageExternalSourcesUseCase manageSourcesUseCase;
    private final ApiIdempotencyPersistenceAdapter idempotencyStore;
    private final ObjectMapper objectMapper;
    private final RecordAdminActionUseCase auditUseCase;

    public AdminExternalSourcesController(
            ManageExternalSourcesUseCase manageSourcesUseCase,
            ApiIdempotencyPersistenceAdapter idempotencyStore,
            ObjectMapper objectMapper,
            RecordAdminActionUseCase auditUseCase) {
        this.manageSourcesUseCase = manageSourcesUseCase;
        this.idempotencyStore = idempotencyStore;
        this.objectMapper = objectMapper;
        this.auditUseCase = auditUseCase;
    }

    @GetMapping
    public List<ExternalSourceView> listAll() {
        return manageSourcesUseCase.listAll();
    }

    @PostMapping
    public ResponseEntity<ExternalSourceView> register(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateExternalSourceRequest request) {
        String path = "/api/v1/external-sources";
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

        ExternalSourceView created;
        try {
            created =
                    manageSourcesUseCase.registerOrReactivate(
                            new RegisterExternalSourceCommand(
                                    request.telegramChatId(),
                                    request.username(),
                                    request.title(),
                                    request.sourceType(),
                                    request.inviteLink()));
        } catch (RuntimeException ex) {
            idempotencyStore.release(reservation);
            throw ex;
        }
        idempotencyStore.complete(reservation, HttpStatus.CREATED.value(), created);
        audit(
                jwt,
                "EXTERNAL_SOURCE_ADDED",
                created,
                Map.of("telegramChatId", created.telegramChatId(), "title", created.title()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created);
    }

    @PatchMapping("/{id}")
    public ResponseEntity<ExternalSourceView> updateStatus(
            @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateSourceStatusRequest request) {
        ExternalSourceView updated =
                manageSourcesUseCase.updateStatus(
                        id, request.status(), IfMatchParser.parse(ifMatch));
        audit(jwt, "EXTERNAL_SOURCE_STATUS_CHANGED", updated, Map.of("status", updated.status()));
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").body(updated);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> remove(
            @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt) {
        manageSourcesUseCase.remove(id, IfMatchParser.parse(ifMatch));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sourceId", id.toString());
        record(jwt, "EXTERNAL_SOURCE_REMOVED", details);
        return ResponseEntity.noContent().build();
    }

    private void audit(
            Jwt jwt, String action, ExternalSourceView source, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sourceId", source.id().toString());
        details.putAll(extra);
        details.put("version", source.version());
        record(jwt, action, details);
    }

    private void record(Jwt jwt, String action, Map<String, Object> details) {
        auditUseCase.record(
                new AdminAction(
                        JwtPrincipalClaims.telegramUserId(jwt),
                        JwtPrincipalClaims.actorName(jwt, "api-admin"),
                        JwtPrincipalClaims.highestRole(jwt, "ADMIN"),
                        action,
                        null,
                        details));
    }

    private ExternalSourceView deserialize(String json) {
        try {
            return objectMapper.readValue(json, ExternalSourceView.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize cached source", e);
        }
    }

    public record CreateExternalSourceRequest(
            @NotNull Long telegramChatId,
            String username,
            @NotBlank String title,
            @NotBlank String sourceType,
            String inviteLink) {}

    public record UpdateSourceStatusRequest(@NotBlank String status) {}
}
