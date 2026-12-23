package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.time.Instant;

public interface HandleModerationCallbackUseCase {

    void handleCallback(ModerationCallbackCommand command);

    record ModerationCallbackCommand(
            long updateId,
            String callbackQueryId,
            long fromTelegramUserId,
            String fromUsername,
            long chatId,
            long messageId,
            String callbackData,
            Instant receivedAt) {}
}
