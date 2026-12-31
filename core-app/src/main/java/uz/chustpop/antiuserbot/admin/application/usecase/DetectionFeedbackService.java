package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.DetectionFeedbackRepository;
import uz.chustpop.antiuserbot.admin.domain.DetectionFeedback;
import uz.chustpop.antiuserbot.admin.domain.DetectionFeedbackVerdict;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberSummary;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Records structured human-in-the-loop review verdicts ({@code CONFIRMED_SUSPICIOUS}, {@code
 * FALSE_POSITIVE}, {@code NEEDS_REVIEW}, {@code INSUFFICIENT_EVIDENCE}) for detection accuracy
 * measurement without ever executing automatic moderation.
 */
@Service
public class DetectionFeedbackService {

    private final DetectionFeedbackRepository repository;
    private final MemberDirectoryQueryPort memberDirectoryPort;
    private final RecordAdminActionUseCase auditUseCase;
    private final Clock clock;

    public DetectionFeedbackService(
            DetectionFeedbackRepository repository,
            MemberDirectoryQueryPort memberDirectoryPort,
            RecordAdminActionUseCase auditUseCase,
            Clock clock) {
        this.repository = repository;
        this.memberDirectoryPort = memberDirectoryPort;
        this.auditUseCase = auditUseCase;
        this.clock = clock;
    }

    @Transactional
    public DetectionFeedback recordFeedback(
            UUID monitoredChatId,
            long telegramUserId,
            DetectionFeedbackVerdict verdict,
            Long reviewerTelegramId,
            String reviewerName,
            String reviewerRole,
            String note) {
        ChatMemberSummary member =
                memberDirectoryPort
                        .findMemberInChat(monitoredChatId, telegramUserId)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Member not found in chat: " + telegramUserId));

        String riskLevel = member.riskLevel() != null ? member.riskLevel() : "LOW";
        int riskScore = member.riskScore() != null ? member.riskScore() : 0;
        String safeNote = note != null && !note.isBlank() ? note.trim() : null;
        if (safeNote != null && safeNote.length() > 500) {
            safeNote = safeNote.substring(0, 500);
        }

        DetectionFeedback feedback =
                new DetectionFeedback(
                        UuidV7.generate(clock),
                        monitoredChatId,
                        member.memberId(),
                        telegramUserId,
                        riskLevel,
                        riskScore,
                        verdict,
                        reviewerTelegramId,
                        reviewerName,
                        reviewerRole,
                        safeNote,
                        clock.instant());
        repository.insert(feedback);

        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("monitoredChatId", monitoredChatId.toString());
        auditDetails.put("telegramUserId", telegramUserId);
        auditDetails.put("verdict", verdict.name());
        auditDetails.put("riskLevelAtReview", riskLevel);
        auditDetails.put("riskScoreAtReview", riskScore);
        auditUseCase.record(
                new AdminAction(
                        reviewerTelegramId,
                        reviewerName,
                        reviewerRole,
                        "DETECTION_FEEDBACK_RECORDED",
                        telegramUserId,
                        auditDetails));
        return feedback;
    }

    @Transactional(readOnly = true)
    public List<DetectionFeedback> listFeedbackForMember(
            UUID monitoredChatId, long telegramUserId, int limit) {
        ChatMemberSummary member =
                memberDirectoryPort
                        .findMemberInChat(monitoredChatId, telegramUserId)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Member not found in chat: " + telegramUserId));
        return repository.listForMember(monitoredChatId, member.memberId(), limit);
    }

    @Transactional(readOnly = true)
    public FeedbackSummary getSummary(UUID monitoredChatId) {
        Map<DetectionFeedbackVerdict, Long> counts = repository.countByVerdict(monitoredChatId);
        long confirmed = counts.getOrDefault(DetectionFeedbackVerdict.CONFIRMED_SUSPICIOUS, 0L);
        long fp = counts.getOrDefault(DetectionFeedbackVerdict.FALSE_POSITIVE, 0L);
        long needsReview = counts.getOrDefault(DetectionFeedbackVerdict.NEEDS_REVIEW, 0L);
        long insufficient = counts.getOrDefault(DetectionFeedbackVerdict.INSUFFICIENT_EVIDENCE, 0L);
        long decided = confirmed + fp;
        Double observedPrecision =
                decided > 0 ? Math.round((confirmed * 10000.0) / decided) / 100.0 : null;
        return new FeedbackSummary(
                confirmed,
                fp,
                needsReview,
                insufficient,
                confirmed + fp + needsReview + insufficient,
                observedPrecision);
    }

    public record FeedbackSummary(
            long confirmedSuspicious,
            long falsePositive,
            long needsReview,
            long insufficientEvidence,
            long totalReviews,
            Double observedPrecisionPercent) {}
}
