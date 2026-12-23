package uz.chustpop.antiuserbot.detection.application.usecase;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.out.EvidenceRepository;
import uz.chustpop.antiuserbot.detection.application.port.out.RiskAssessmentRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;

@Service
public class DetectionQueryService implements DetectionQueryPort {

    private final RiskAssessmentRepository riskRepository;
    private final EvidenceRepository evidenceRepository;
    private final MemberQueryPort memberQueryPort;

    public DetectionQueryService(
            RiskAssessmentRepository riskRepository,
            EvidenceRepository evidenceRepository,
            MemberQueryPort memberQueryPort) {
        this.riskRepository = riskRepository;
        this.evidenceRepository = evidenceRepository;
        this.memberQueryPort = memberQueryPort;
    }

    @Override
    @Transactional(readOnly = true)
    public SuspiciousMemberPage listSuspiciousMembers(String level, String cursor, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        return riskRepository.findSuspiciousMembers(level, cursor, safeLimit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SuspiciousMemberDetail> getMemberDetail(long telegramUserId) {
        Optional<MemberSnapshot> memberOpt = memberQueryPort.findByTelegramUserId(telegramUserId);
        if (memberOpt.isEmpty()) {
            return Optional.empty();
        }
        MemberSnapshot member = memberOpt.get();
        List<String> previousUsernames = memberQueryPort.findPreviousUsernames(member.id());
        List<RiskSnapshot> history = riskRepository.findHistory(member.id());
        RiskSnapshot current =
                history.stream().filter(RiskSnapshot::current).findFirst().orElse(null);
        List<EvidenceView> evidences =
                evidenceRepository.findByMemberId(member.id()).stream()
                        .map(
                                e ->
                                        new EvidenceView(
                                                e.id(),
                                                e.signalCode().name(),
                                                e.occurredAt(),
                                                e.externalLink(),
                                                e.summary()))
                        .toList();

        return Optional.of(
                new SuspiciousMemberDetail(
                        member.id(),
                        member.telegramUserId(),
                        member.currentUsername(),
                        previousUsernames,
                        member.firstName(),
                        member.lastName(),
                        member.joinedAt(),
                        member.membershipStatus(),
                        current,
                        history,
                        evidences));
    }

    @Override
    @Transactional(readOnly = true)
    public DetectionStats getStats(Instant from, Instant to) {
        return riskRepository.computeStats(from, to);
    }
}
