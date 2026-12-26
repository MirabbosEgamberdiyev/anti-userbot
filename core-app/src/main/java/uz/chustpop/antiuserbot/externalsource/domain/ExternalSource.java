package uz.chustpop.antiuserbot.externalsource.domain;

import java.time.Instant;
import java.util.UUID;

public record ExternalSource(
        UUID id,
        UUID monitoredChatId,
        long telegramChatId,
        String username,
        String title,
        ExternalSourceType sourceType,
        ExternalSourceStatus status,
        String inviteLink,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public ExternalSource(
            UUID id,
            long telegramChatId,
            String username,
            String title,
            ExternalSourceType sourceType,
            ExternalSourceStatus status,
            String inviteLink,
            Instant createdAt,
            Instant updatedAt,
            long version) {
        this(
                id,
                null,
                telegramChatId,
                username,
                title,
                sourceType,
                status,
                inviteLink,
                createdAt,
                updatedAt,
                version);
    }
}
