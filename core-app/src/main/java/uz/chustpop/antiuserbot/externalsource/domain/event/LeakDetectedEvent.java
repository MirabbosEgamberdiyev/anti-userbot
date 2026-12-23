package uz.chustpop.antiuserbot.externalsource.domain.event;

import java.time.Instant;
import java.util.UUID;

public record LeakDetectedEvent(
        UUID leakMatchId,
        UUID externalSourceId,
        String sourceTitle,
        String sourceUsername,
        UUID externalMessageId,
        String externalMessageLink,
        Long externalAuthorId,
        String externalAuthorUsername,
        UUID externalAuthorMemberId,
        boolean externalAuthorInGroup,
        UUID originalMemberId,
        Long originalTelegramUserId,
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
        boolean forwardedOriginal) {}
