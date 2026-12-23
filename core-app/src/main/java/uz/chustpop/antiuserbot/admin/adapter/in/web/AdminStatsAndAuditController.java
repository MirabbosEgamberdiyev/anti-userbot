package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort.AuditLogEntry;

@RestController
@RequestMapping("/api/v1")
public class AdminStatsAndAuditController {

    private final DetectionQueryPort detectionQueryPort;
    private final AuditLogQueryPort auditLogQueryPort;
    private final Clock clock;

    public AdminStatsAndAuditController(
            DetectionQueryPort detectionQueryPort,
            AuditLogQueryPort auditLogQueryPort,
            Clock clock) {
        this.detectionQueryPort = detectionQueryPort;
        this.auditLogQueryPort = auditLogQueryPort;
        this.clock = clock;
    }

    @GetMapping("/stats/detection")
    public DetectionStats getStats(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to) {
        Instant effectiveTo = to != null ? to : clock.instant();
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(Duration.ofDays(7));
        return detectionQueryPort.getStats(effectiveFrom, effectiveTo);
    }

    @GetMapping("/audit-log")
    public List<AuditLogEntry> getAuditLog(@RequestParam(defaultValue = "50") int limit) {
        return auditLogQueryPort.listRecent(limit);
    }
}
