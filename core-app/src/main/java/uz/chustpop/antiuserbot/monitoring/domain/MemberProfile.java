package uz.chustpop.antiuserbot.monitoring.domain;

import java.time.Instant;
import java.util.UUID;

public record MemberProfile(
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
        Instant lastSeenAt) {}
