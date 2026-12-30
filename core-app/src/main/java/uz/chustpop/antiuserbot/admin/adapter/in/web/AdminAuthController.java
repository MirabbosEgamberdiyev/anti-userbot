package uz.chustpop.antiuserbot.admin.adapter.in.web;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.TokenGrant;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;

@RestController
@RequestMapping("/api/v1/auth")
public class AdminAuthController {

    private static final Logger log = LoggerFactory.getLogger(AdminAuthController.class);

    private final AdminAuthService authService;
    private final LoginAttemptGuard attemptGuard;
    private final MeterRegistry meterRegistry;
    private final RecordAdminActionUseCase auditUseCase;

    public AdminAuthController(
            AdminAuthService authService,
            LoginAttemptGuard attemptGuard,
            MeterRegistry meterRegistry,
            RecordAdminActionUseCase auditUseCase) {
        this.authService = authService;
        this.attemptGuard = attemptGuard;
        this.meterRegistry = meterRegistry;
        this.auditUseCase = auditUseCase;
        for (String outcome : new String[] {"success", "rejected", "throttled"}) {
            meterRegistry.counter("admin_login_attempts_total", "outcome", outcome);
        }
    }

    @PostMapping("/token")
    public ResponseEntity<?> exchangeCode(
            @Valid @RequestBody ExchangeCodeRequest request, HttpServletRequest httpRequest) {
        String client = httpRequest.getRemoteAddr();
        Optional<Duration> blocked = attemptGuard.blockedFor(client);
        if (blocked.isPresent()) {
            meterRegistry.counter("admin_login_attempts_total", "outcome", "throttled").increment();
            long retryAfter = Math.max(1, blocked.get().toSeconds());
            ProblemDetail problem =
                    ProblemDetail.forStatusAndDetail(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "Juda ko'p noto'g'ri urinish. Keyinroq qayta urinib ko'ring.");
            problem.setTitle("Too Many Requests");
            problem.setType(URI.create("https://anti-userbot.local/problems/too-many-requests"));
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter))
                    .body(problem);
        }
        Optional<TokenGrant> tokenOpt = authService.exchangeCodeForToken(request.code());
        if (tokenOpt.isEmpty()) {
            attemptGuard.recordFailure(client);
            meterRegistry.counter("admin_login_attempts_total", "outcome", "rejected").increment();
            log.warn("Rejected admin login code exchange");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        attemptGuard.recordSuccess(client);
        meterRegistry.counter("admin_login_attempts_total", "outcome", "success").increment();
        TokenGrant grant = tokenOpt.get();
        Long telegramUserId = telegramUserIdOf(grant.subject());
        auditUseCase.record(
                new AdminAction(
                        telegramUserId,
                        grant.subject(),
                        grant.role(),
                        "ADMIN_WEB_LOGIN",
                        null,
                        Map.of("expiresAt", grant.expiresAt().toString())));
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(tokenOpt.get());
    }

    /**
     * Server-side idempotent logout: records the current JWT's {@code jti} in {@code
     * revoked_jwt_tokens} so subsequent requests with the same token immediately fail with 401.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt) {
        if (jwt != null) {
            String jti = jwt.getId();
            String subject = jwt.getSubject();
            authService.revokeSession(jti, subject, jwt.getExpiresAt());
            Long telegramUserId = JwtPrincipalClaims.telegramUserId(jwt);
            String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
            auditUseCase.record(
                    new AdminAction(
                            telegramUserId,
                            subject,
                            role,
                            "ADMIN_WEB_LOGOUT",
                            null,
                            Map.of(
                                    "hasJti",
                                    jti != null && !jti.isBlank(),
                                    "expiresAt",
                                    jwt.getExpiresAt() != null
                                            ? jwt.getExpiresAt().toString()
                                            : "unknown")));
        }
        return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    private static Long telegramUserIdOf(String subject) {
        if (subject == null || !subject.startsWith("tg:")) {
            return null;
        }
        try {
            return Long.parseLong(subject.substring(3));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public record ExchangeCodeRequest(@NotBlank @Size(max = 32) String code) {}
}
