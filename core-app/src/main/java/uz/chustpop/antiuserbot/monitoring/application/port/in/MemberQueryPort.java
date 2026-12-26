package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemberQueryPort {

    Optional<MemberSnapshot> findByTelegramUserId(long telegramUserId);

    default Optional<MemberSnapshot> findByChatAndTelegramUserId(
            UUID monitoredChatId, long telegramUserId) {
        return findByTelegramUserId(telegramUserId);
    }

    Optional<MemberSnapshot> findByUsername(String username);

    Optional<MemberSnapshot> findById(UUID memberId);

    List<String> findPreviousUsernames(UUID memberId);

    long countRecentJoinersSince(Instant since);

    /**
     * @throws MembershipUnavailableException when the member is unknown here and Telegram did not
     *     answer
     */
    Optional<MemberSnapshot> checkAndSyncGroupMembership(
            long telegramUserId, String fallbackUsername);

    default Optional<MemberSnapshot> checkAndSyncGroupMembership(
            UUID monitoredChatId,
            long groupTelegramChatId,
            long telegramUserId,
            String fallbackUsername) {
        return checkAndSyncGroupMembership(telegramUserId, fallbackUsername);
    }

    /**
     * @throws MembershipUnavailableException when Telegram did not answer
     */
    boolean isLiveGroupAdmin(long telegramUserId);

    default boolean isLiveGroupAdmin(long groupTelegramChatId, long telegramUserId) {
        return isLiveGroupAdmin(telegramUserId);
    }

    void markMembershipStatus(UUID memberId, String newStatus);

    default void markMutedStatus(UUID memberId, String newStatus, Instant mutedUntil) {
        markMembershipStatus(memberId, newStatus);
    }

    record MemberSnapshot(
            UUID id,
            UUID monitoredChatId,
            long telegramUserId,
            String currentUsername,
            String firstName,
            String lastName,
            String bio,
            Boolean hasProfilePhoto,
            Instant joinedAt,
            String membershipStatus,
            boolean activeInGroup,
            boolean groupAdmin,
            int messageCount,
            Instant mutedUntil,
            Instant lastSeenAt) {

        public MemberSnapshot(
                UUID id,
                long telegramUserId,
                String currentUsername,
                String firstName,
                String lastName,
                String bio,
                Boolean hasProfilePhoto,
                Instant joinedAt,
                String membershipStatus,
                boolean activeInGroup,
                boolean groupAdmin) {
            this(
                    id,
                    null,
                    telegramUserId,
                    currentUsername,
                    firstName,
                    lastName,
                    bio,
                    hasProfilePhoto,
                    joinedAt,
                    membershipStatus,
                    activeInGroup,
                    groupAdmin,
                    0,
                    null,
                    null);
        }
    }
}
