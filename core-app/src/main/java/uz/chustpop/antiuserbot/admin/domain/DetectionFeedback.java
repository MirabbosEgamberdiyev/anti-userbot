package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

public record DetectionFeedback(
        UUID id,
        UUID monitoredChatId,
        UUID memberId,
        long telegramUserId,
        String riskLevelAtReview,
        int riskScoreAtReview,
        DetectionFeedbackVerdict verdict,
        Long reviewerTelegramId,
        String reviewerName,
        String reviewerRole,
        String note,
        Instant createdAt) {}
