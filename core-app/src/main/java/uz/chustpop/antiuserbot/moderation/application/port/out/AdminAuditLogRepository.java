package uz.chustpop.antiuserbot.moderation.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort.AuditLogEntry;

public interface AdminAuditLogRepository {

    void append(NewAuditLog entry);

    List<AuditLogEntry> findRecent(int limit);

    record NewAuditLog(
            UUID id,
            Long actorTelegramId,
            String actorUsername,
            String actorRole,
            String action,
            UUID targetMemberId,
            Long targetTelegramUserId,
            Map<String, Object> details,
            String traceId,
            Instant occurredAt) {}
}
