package uz.chustpop.antiuserbot.externalsource.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSource;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceStatus;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceType;

public interface ExternalSourceRepository {

    List<ExternalSource> findAll();

    default List<ExternalSource> findForChat(UUID monitoredChatId) {
        return findAll();
    }

    List<ExternalSource> findByStatus(ExternalSourceStatus status);

    Optional<ExternalSource> findByTelegramChatId(long telegramChatId);

    Optional<ExternalSource> findById(UUID id);

    ExternalSource upsert(
            UUID id,
            long telegramChatId,
            String username,
            String title,
            ExternalSourceType sourceType,
            String inviteLink,
            Instant now);

    default ExternalSource upsertForChat(
            UUID id,
            UUID monitoredChatId,
            long telegramChatId,
            String username,
            String title,
            ExternalSourceType sourceType,
            String inviteLink,
            Instant now) {
        return upsert(id, telegramChatId, username, title, sourceType, inviteLink, now);
    }

    ExternalSource updateStatus(
            UUID id, ExternalSourceStatus status, Optional<Long> expectedVersion, Instant now);
}
