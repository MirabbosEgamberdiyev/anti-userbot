package uz.chustpop.antiuserbot.moderation.application.usecase;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository.NewAuditLog;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class AdminAuditService implements RecordAdminActionUseCase {

    private final AdminAuditLogRepository repository;
    private final Clock clock;

    public AdminAuditService(AdminAuditLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void record(AdminAction action) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (action.details() != null) {
            action.details()
                    .forEach(
                            (key, value) -> {
                                if (value != null) {
                                    details.put(key, value);
                                }
                            });
        }
        repository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        action.actorTelegramId(),
                        action.actorName(),
                        action.actorRole() == null || action.actorRole().isBlank()
                                ? "UNKNOWN"
                                : action.actorRole(),
                        action.action(),
                        null,
                        action.targetTelegramUserId(),
                        details,
                        MDC.get("traceId"),
                        clock.instant()));
    }
}
