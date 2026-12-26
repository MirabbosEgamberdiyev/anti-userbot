package uz.chustpop.antiuserbot.monitoring.domain;

import java.time.Instant;
import java.util.UUID;

public record MemberProfile(
        UUID id,
        UUID monitoredChatId,
        long telegramUserId,
        String currentUsername,
        String firstName,
        String lastName,
        String bio,
        Boolean hasProfilePhoto,
        Instant joinedAt,
        MembershipStatus membershipStatus,
        int messageCount,
        Instant mutedUntil,
        Instant firstSeenAt,
        Instant lastSeenAt) {

    public MemberProfile(
            UUID id,
            long telegramUserId,
            String currentUsername,
            String firstName,
            String lastName,
            String bio,
            Boolean hasProfilePhoto,
            Instant joinedAt,
            MembershipStatus membershipStatus,
            Instant firstSeenAt,
            Instant lastSeenAt) {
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
                0,
                null,
                firstSeenAt,
                lastSeenAt);
    }
}
