package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemberQueryPort {

    Optional<MemberSnapshot> findByTelegramUserId(long telegramUserId);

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

    /**
     * @throws MembershipUnavailableException when Telegram did not answer
     */
    boolean isLiveGroupAdmin(long telegramUserId);

    void markMembershipStatus(UUID memberId, String newStatus);

    record MemberSnapshot(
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
            boolean groupAdmin) {}
}
