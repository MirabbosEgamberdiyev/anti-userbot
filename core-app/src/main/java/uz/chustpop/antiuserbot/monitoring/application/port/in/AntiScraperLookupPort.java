package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only monitoring lookups used by anti-scraper backlink matching and leak correlation. */
public interface AntiScraperLookupPort {

    Optional<GroupMessageRef> findGroupMessageByTelegramMessageId(
            UUID monitoredChatId, long telegramMessageId);

    Optional<GroupMessageRef> findGroupMessageByChatUsernameAndMessageId(
            String chatUsername, long telegramMessageId);

    Optional<GroupMessageRef> findGroupMessageById(UUID groupMessageId);

    List<SilentJoinerRow> findRecentSilentJoiners(
            UUID monitoredChatId, Instant leakAt, int windowHours, int limit);

    List<CrossGroupSilentMemberRow> findCrossGroupSilentMembers(List<UUID> chatIds, int limit);

    List<CandidateGroupAdRow> findRecentGroupMessagesForMatch(
            UUID monitoredChatId, Instant from, Instant to, int limit);

    record GroupMessageRef(
            UUID groupMessageId,
            UUID monitoredChatId,
            long chatTelegramId,
            String chatTitle,
            String chatUsername,
            long telegramMessageId,
            UUID memberId,
            Long authorTelegramUserId,
            String authorUsername,
            String authorDisplayName,
            String maskedText,
            Instant sentAt,
            String route,
            byte[] phoneHmac,
            Long simhash,
            byte[] normalizedTextHash) {}

    record SilentJoinerRow(
            UUID memberId,
            long telegramUserId,
            String username,
            String firstName,
            String lastName,
            Boolean hasProfilePhoto,
            Instant joinedAt,
            int messageCount,
            String membershipStatus) {}

    record CrossGroupSilentMemberRow(
            long telegramUserId,
            String username,
            String firstName,
            String lastName,
            Boolean hasProfilePhoto,
            int sharedChatCount,
            List<String> chatTitles,
            int totalMessages,
            Instant earliestJoinAt,
            Instant latestJoinAt) {}

    record CandidateGroupAdRow(
            UUID groupMessageId,
            UUID monitoredChatId,
            long telegramMessageId,
            UUID memberId,
            Long authorTelegramUserId,
            String authorUsername,
            String authorDisplayName,
            String maskedText,
            String route,
            byte[] phoneHmac,
            Long simhash,
            byte[] normalizedTextHash,
            Instant sentAt) {}
}
