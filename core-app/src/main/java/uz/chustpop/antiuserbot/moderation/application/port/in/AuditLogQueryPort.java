package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AuditLogQueryPort {

    List<AuditLogEntry> listRecent(int limit);

    record AuditLogEntry(
            UUID id,
            Long actorTelegramId,
            String actorUsername,
            String actorRole,
            String action,
            UUID targetMemberId,
            Long targetTelegramUserId,
            String detailsJson,
            String traceId,
            Instant occurredAt) {}
}
