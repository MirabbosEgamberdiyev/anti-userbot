package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.UUID;

public interface GroupMessageRepository {

    UUID upsertGroupMessage(UpsertGroupMessageCommand command);

    void updateClassification(
            UUID groupMessageId, String messageType, String maskedText, Instant now);

    record UpsertGroupMessageCommand(
            UUID id,
            UUID monitoredChatId,
            long chatId,
            long messageId,
            UUID memberId,
            Long telegramUserId,
            Long senderChatId,
            String messageType,
            String maskedText,
            Instant sentAt,
            Instant editedAt,
            Instant now) {

        public UpsertGroupMessageCommand(
                UUID id,
                long chatId,
                long messageId,
                UUID memberId,
                Long telegramUserId,
                Long senderChatId,
                String messageType,
                String maskedText,
                Instant sentAt,
                Instant editedAt,
                Instant now) {
            this(
                    id,
                    null,
                    chatId,
                    messageId,
                    memberId,
                    telegramUserId,
                    senderChatId,
                    messageType,
                    maskedText,
                    sentAt,
                    editedAt,
                    now);
        }
    }
}
