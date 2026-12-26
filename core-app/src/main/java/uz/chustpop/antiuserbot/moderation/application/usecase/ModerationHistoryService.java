package uz.chustpop.antiuserbot.moderation.application.usecase;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.moderation.application.port.in.AuditLogQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.ModerationDecisionRepository;

/** Read-only query service for admin audit entries and member moderation history. */
@Service
public class ModerationHistoryService implements AuditLogQueryPort, ModerationHistoryQueryPort {

    private final AdminAuditLogRepository auditLogRepository;
    private final ModerationDecisionRepository decisionRepository;

    public ModerationHistoryService(
            AdminAuditLogRepository auditLogRepository,
            ModerationDecisionRepository decisionRepository) {
        this.auditLogRepository = auditLogRepository;
        this.decisionRepository = decisionRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditLogEntry> listRecent(int limit) {
        return auditLogRepository.findRecent(Math.max(1, Math.min(limit, 200)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ModerationDecisionView> findDecisionsForMember(UUID memberId) {
        return decisionRepository.findDecisionsForMember(memberId);
    }
}
