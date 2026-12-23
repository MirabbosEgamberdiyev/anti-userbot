package uz.chustpop.antiuserbot.externalsource.domain;

import java.time.Instant;
import java.util.UUID;

public record ExternalSource(
        UUID id,
        long telegramChatId,
        String username,
        String title,
        ExternalSourceType sourceType,
        ExternalSourceStatus status,
        String inviteLink,
        Instant createdAt,
        Instant updatedAt,
        long version) {}
