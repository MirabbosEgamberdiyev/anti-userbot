package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

public record LeakSuspectSummary(
        UUID memberId,
        long telegramUserId,
        String username,
        String firstName,
        String lastName,
        Boolean hasProfilePhoto,
        Instant joinedAt,
        int messageCount,
        int leakWindowHits,
        int totalScore,
        Instant lastObservedAt,
        String latestNote) {}
