package uz.chustpop.antiuserbot.externalsource.application.port.in;

import java.time.Instant;

public interface IngestExternalMessageUseCase {

    IngestResult ingest(IngestExternalMessageCommand command);

    record IngestExternalMessageCommand(
            long sourceChatId,
            long messageId,
            Long externalAuthorId,
            String externalAuthorUsername,
            String messageLink,
            String rawText,
            Instant publishedAt,
            Long forwardOriginUserId,
            Long forwardOriginChatId,
            boolean edited) {

        public IngestExternalMessageCommand(
                long sourceChatId,
                long messageId,
                Long externalAuthorId,
                String externalAuthorUsername,
                String messageLink,
                String rawText,
                Instant publishedAt) {
            this(
                    sourceChatId,
                    messageId,
                    externalAuthorId,
                    externalAuthorUsername,
                    messageLink,
                    rawText,
                    publishedAt,
                    null,
                    null,
                    false);
        }
    }

    record IngestResult(boolean accepted, boolean duplicate, int matchesFound) {}
}
