package uz.chustpop.antiuserbot.detection.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Open/Closed extension point: each detection signal implements this interface. */
public interface SignalEvaluator {

    Optional<SignalFinding> evaluate(SignalEvaluationContext context);

    record SignalFinding(
            SignalCode signalCode,
            String dedupKey,
            Instant occurredAt,
            String externalLink,
            String summary,
            Map<String, Object> details) {}

    record SignalEvaluationContext(
            UUID memberId,
            long telegramUserId,
            String username,
            String firstName,
            String lastName,
            String bio,
            boolean hasProfilePhoto,
            Instant joinedAt,
            boolean joinEvent,
            long recentJoinersCount,
            int b1MinWaveSize,
            int c2RecentJoinHours,
            LeakSignalInput leakInput,
            long distinctLeakSourcesCount,
            Instant now) {}

    record LeakSignalInput(
            UUID leakMatchId,
            UUID externalSourceId,
            String sourceTitle,
            String sourceUsername,
            String externalMessageLink,
            String originalAuthorName,
            Instant originalSentAt,
            Instant externalPublishedAt,
            long delaySeconds,
            double similarityScore,
            boolean phoneMatched,
            boolean routeMatched,
            boolean a2TriggeredForSource,
            long a2CountIn24h,
            boolean exactCopy,
            boolean forwardedOriginal,
            long a3MaxDelaySeconds) {

        public LeakSignalInput(
                UUID leakMatchId,
                UUID externalSourceId,
                String sourceTitle,
                String sourceUsername,
                String externalMessageLink,
                String originalAuthorName,
                Instant originalSentAt,
                Instant externalPublishedAt,
                long delaySeconds,
                double similarityScore,
                boolean phoneMatched,
                boolean routeMatched,
                boolean a2TriggeredForSource,
                long a2CountIn24h) {
            this(
                    leakMatchId,
                    externalSourceId,
                    sourceTitle,
                    sourceUsername,
                    externalMessageLink,
                    originalAuthorName,
                    originalSentAt,
                    externalPublishedAt,
                    delaySeconds,
                    similarityScore,
                    phoneMatched,
                    routeMatched,
                    a2TriggeredForSource,
                    a2CountIn24h,
                    false,
                    false,
                    10L);
        }
    }
}
