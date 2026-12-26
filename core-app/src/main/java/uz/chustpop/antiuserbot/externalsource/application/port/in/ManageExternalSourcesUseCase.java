package uz.chustpop.antiuserbot.externalsource.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ManageExternalSourcesUseCase {

    List<ExternalSourceView> listAll();

    default List<ExternalSourceView> listForChat(UUID monitoredChatId) {
        return listAll();
    }

    default Optional<ExternalSourceView> findById(UUID id) {
        return listAll().stream().filter(s -> s.id().equals(id)).findFirst();
    }

    List<ExternalSourceView> listActive();

    ExternalSourceView registerOrReactivate(RegisterExternalSourceCommand command);

    ExternalSourceView updateStatus(UUID id, String newStatus, Optional<Long> expectedVersion);

    void remove(UUID id, Optional<Long> expectedVersion);

    record RegisterExternalSourceCommand(
            UUID monitoredChatId,
            long telegramChatId,
            String username,
            String title,
            String sourceType,
            String inviteLink) {

        public RegisterExternalSourceCommand(
                long telegramChatId,
                String username,
                String title,
                String sourceType,
                String inviteLink) {
            this(null, telegramChatId, username, title, sourceType, inviteLink);
        }
    }

    record ExternalSourceView(
            UUID id,
            UUID monitoredChatId,
            long telegramChatId,
            String username,
            String title,
            String sourceType,
            String status,
            String inviteLink,
            Instant createdAt,
            Instant updatedAt,
            long version) {

        public ExternalSourceView(
                UUID id,
                long telegramChatId,
                String username,
                String title,
                String sourceType,
                String status,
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
}
