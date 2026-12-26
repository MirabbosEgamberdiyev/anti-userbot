package uz.chustpop.antiuserbot.externalsource.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface LeakMatchRepository {

    boolean insertIfAbsent(NewLeakMatch match);

    /** Group ads this external message is already known to be a copy of. */
    List<UUID> findMatchedGroupMessages(UUID externalMessageId);

    long countFastCopiesForSourceSince(UUID externalSourceId, long maxDelaySeconds, Instant since);

    record NewLeakMatch(
            UUID id,
            UUID externalMessageId,
            UUID groupMessageId,
            UUID externalSourceId,
            UUID originalMemberId,
            Long originalTelegramUserId,
            Long externalAuthorId,
            String externalAuthorUsername,
            boolean externalAuthorInGroup,
            double similarityScore,
            boolean phoneMatched,
            boolean routeMatched,
            long delaySeconds,
            String matchReason,
            boolean exactCopy,
            boolean forwardedOriginal,
            Instant createdAt) {}
}
