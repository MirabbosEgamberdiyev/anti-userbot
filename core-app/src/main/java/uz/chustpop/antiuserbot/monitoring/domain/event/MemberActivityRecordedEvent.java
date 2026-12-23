package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;
import java.util.UUID;

public record MemberActivityRecordedEvent(
        UUID memberId,
        long telegramUserId,
        String username,
        String firstName,
        String lastName,
        String bio,
        boolean hasProfilePhoto,
        Instant joinedAt,
        String membershipStatus,
        boolean joinEvent,
        Instant occurredAt) {}
