package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AccessibleChat;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort.AuditLogEntry;

@RestController
@RequestMapping("/api/v1")
public class AdminStatsAndAuditController {

    private final DetectionQueryPort detectionQueryPort;
    private final AuditLogQueryPort auditLogQueryPort;
    private final ChatAccessAuthorizationService authorizationService;
    private final Clock clock;

    public AdminStatsAndAuditController(
            DetectionQueryPort detectionQueryPort,
            AuditLogQueryPort auditLogQueryPort,
            ChatAccessAuthorizationService authorizationService,
            Clock clock) {
        this.detectionQueryPort = detectionQueryPort;
        this.auditLogQueryPort = auditLogQueryPort;
        this.authorizationService = authorizationService;
        this.clock = clock;
    }

    @GetMapping("/stats/detection")
    public DetectionStats getStats(
            @RequestParam(required = false) UUID chatId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @AuthenticationPrincipal Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        UUID scopedChat = chatId;
        if (scopedChat != null) {
            authorizationService.requireReadAccess(scopedChat, role, tgId);
        } else if (!authorizationService.isGlobalRole(role)) {
            List<AccessibleChat> accessible = authorizationService.listAccessibleChats(role, tgId);
            if (accessible.isEmpty()) {
                throw new AccessDeniedException("No active chat access");
            }
            scopedChat = accessible.getFirst().chat().id();
        }
        Instant effectiveTo = to != null ? to : clock.instant();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(Duration.ofDays(7));
        return scopedChat != null
                ? detectionQueryPort.getStatsForChat(scopedChat, effectiveFrom, effectiveTo)
                : detectionQueryPort.getStats(effectiveFrom, effectiveTo);
    }

    @GetMapping("/audit-log")
    public List<AuditLogEntry> getAuditLog(@RequestParam(defaultValue = "50") int limit) {
        return auditLogQueryPort.listRecent(limit);
    }
}
