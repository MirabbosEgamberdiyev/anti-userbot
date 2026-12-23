package uz.chustpop.antiuserbot.externalsource.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ManageExternalSourcesUseCase {

    List<ExternalSourceView> listAll();

    List<ExternalSourceView> listActive();

    ExternalSourceView registerOrReactivate(RegisterExternalSourceCommand command);

    ExternalSourceView updateStatus(UUID id, String newStatus, Optional<Long> expectedVersion);

    void remove(UUID id, Optional<Long> expectedVersion);

    record RegisterExternalSourceCommand(
            long telegramChatId,
            String username,
            String title,
            String sourceType,
            String inviteLink) {}

    record ExternalSourceView(
            UUID id,
            long telegramChatId,
            String username,
            String title,
            String sourceType,
            String status,
            String inviteLink,
            Instant createdAt,
            Instant updatedAt,
            long version) {}
}
