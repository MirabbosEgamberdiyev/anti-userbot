package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberPage;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberStats;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberSummary;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.MemberDirectoryFilter;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

public interface MemberRepository {

    MemberProfile upsertMember(UpsertMemberCommand command);

    Optional<MemberProfile> findByTelegramUserId(long telegramUserId);

    default Optional<MemberProfile> findByChatAndTelegramUserId(
            UUID monitoredChatId, long telegramUserId) {
        return findByTelegramUserId(telegramUserId);
    }

    Optional<MemberProfile> findByUsername(String username);

    Optional<MemberProfile> findById(UUID memberId);

    List<String> findUsernameHistory(UUID memberId);

    long countJoinersSince(Instant since);

    void updateStatus(UUID memberId, MembershipStatus status, Instant now);

    default void updateMutedStatus(
            UUID memberId, MembershipStatus status, Instant mutedUntil, Instant now) {
        updateStatus(memberId, status, now);
    }

    /** Another group is watched from now on: who is in it has to be learnt anew. */
    void forgetMemberships(Instant now);

    default ChatMemberPage listChatMembers(MemberDirectoryFilter filter, Instant now) {
        return new ChatMemberPage(
                List.of(), null, computeChatMemberStats(filter.monitoredChatId(), now));
    }

    default ChatMemberStats computeChatMemberStats(UUID monitoredChatId, Instant now) {
        return new ChatMemberStats(0, 0, 0, 0, 0, 0, 0, 0);
    }

    default Optional<ChatMemberSummary> findChatMemberSummary(
            UUID monitoredChatId, long telegramUserId) {
        return Optional.empty();
    }

    /**
     * @param monitoredChatId optional tenant chat ID ({@code monitored_chats.id}); null only for
     *     legacy single-group callers.
     * @param joinedAt set only for a real join (inactive to active); a rejoin replaces the old
     *     value so that "recently joined" signals see the new join.
     * @param profileAuthoritative the name fields come from a Telegram {@code User} object, where a
     *     missing username means the user has none (it was removed), not "unknown".
     * @param statusInferred the status is inferred from activity (a message or reaction) and must
     *     not downgrade a known ADMIN/CREATOR/RESTRICTED status.
     * @param incrementMessageCount whether to increment {@code message_count} by 1 on this upsert.
     */
    record UpsertMemberCommand(
            UUID monitoredChatId,
            long telegramUserId,
            String username,
            String firstName,
            String lastName,
            String bio,
            Boolean hasProfilePhoto,
            Instant joinedAt,
            MembershipStatus statusIfKnown,
            Instant seenAt,
            boolean profileAuthoritative,
            boolean statusInferred,
            boolean incrementMessageCount) {

        public UpsertMemberCommand(
                long telegramUserId,
                String username,
                String firstName,
                String lastName,
                String bio,
                Boolean hasProfilePhoto,
                Instant joinedAt,
                MembershipStatus statusIfKnown,
                Instant seenAt) {
            this(
                    null,
                    telegramUserId,
                    username,
                    firstName,
                    lastName,
                    bio,
                    hasProfilePhoto,
                    joinedAt,
                    statusIfKnown,
                    seenAt,
                    false,
                    false,
                    false);
        }

        public UpsertMemberCommand(
                long telegramUserId,
                String username,
                String firstName,
                String lastName,
                String bio,
                Boolean hasProfilePhoto,
                Instant joinedAt,
                MembershipStatus statusIfKnown,
                Instant seenAt,
                boolean profileAuthoritative,
                boolean statusInferred) {
            this(
                    null,
                    telegramUserId,
                    username,
                    firstName,
                    lastName,
                    bio,
                    hasProfilePhoto,
                    joinedAt,
                    statusIfKnown,
                    seenAt,
                    profileAuthoritative,
                    statusInferred,
                    false);
        }
    }
}
