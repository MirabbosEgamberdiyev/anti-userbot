package uz.chustpop.antiuserbot.classification.application.port.in;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ClassifyGroupMessageUseCase {

    ClassificationOutcome classifyAndPersistFingerprint(ClassifyGroupMessageCommand command);

    record ClassifyGroupMessageCommand(
            UUID groupMessageId,
            UUID memberId,
            Long telegramUserId,
            String rawText,
            Instant sentAt) {}

    record ClassificationOutcome(
            String messageType,
            String maskedText,
            String route,
            Optional<byte[]> phoneHmac,
            long simhash) {

        public boolean isPassengerAvailable() {
            return "PASSENGER_AVAILABLE".equals(messageType);
        }
    }
}
