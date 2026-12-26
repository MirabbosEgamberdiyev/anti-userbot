package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.monitoring.domain.MemberNote;

/** Inbound port for full tenant-scoped member directory, KPI counts, and admin notes. */
public interface MemberDirectoryQueryPort {

    ChatMemberPage listMembers(MemberDirectoryFilter filter);

    ChatMemberStats getMemberStats(UUID monitoredChatId);

    Optional<ChatMemberSummary> findMemberInChat(UUID monitoredChatId, long telegramUserId);

    List<MemberNote> listNotes(UUID monitoredChatId, UUID memberId, int limit);

    MemberNote addNote(
            UUID monitoredChatId,
            long telegramUserId,
            Long authorTelegramId,
            String authorDisplayName,
            String noteText);

    record MemberDirectoryFilter(
            UUID monitoredChatId,
            String status,
            String riskLevel,
            Boolean whitelisted,
            Integer joinedWithinHours,
            String query,
            String cursor,
            int limit) {}

    record ChatMemberPage(
            List<ChatMemberSummary> items, String nextCursor, ChatMemberStats stats) {}

    record ChatMemberStats(
            long totalMembers,
            long activeMembers,
            long joinedLast24h,
            long mutedMembers,
            long bannedMembers,
            long leftMembers,
            long suspiciousMembers,
            long whitelistedMembers) {}

    record ChatMemberSummary(
            UUID memberId,
            UUID monitoredChatId,
            long telegramUserId,
            String currentUsername,
            String firstName,
            String lastName,
            String bio,
            Boolean hasProfilePhoto,
            String membershipStatus,
            int messageCount,
            Instant joinedAt,
            Instant lastSeenAt,
            Instant mutedUntil,
            String riskLevel,
            Integer riskScore,
            String riskExplanation,
            boolean whitelisted) {}
}
