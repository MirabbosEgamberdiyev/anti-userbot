package uz.chustpop.antiuserbot.alerting.application.port.out;

import java.util.List;

public interface TelegramMessagingClient {

    TelegramSendResult sendMessage(SendMessageCommand command);

    TelegramSendResult editMessageText(EditMessageCommand command);

    void answerCallbackQuery(String callbackQueryId, String text, boolean showAlert);

    /** Deletes a message; returns false when Telegram refuses (too old, no rights, gone). */
    boolean deleteMessage(long chatId, long messageId);

    /** {@code replyToMessageId} is optional; the message is sent even if that one is gone. */
    record SendMessageCommand(
            long chatId,
            String text,
            List<List<InlineButton>> inlineKeyboard,
            Long replyToMessageId) {

        public SendMessageCommand(
                long chatId, String text, List<List<InlineButton>> inlineKeyboard) {
            this(chatId, text, inlineKeyboard, null);
        }
    }

    record EditMessageCommand(
            long chatId, long messageId, String text, List<List<InlineButton>> inlineKeyboard) {}

    record InlineButton(String text, String callbackData, String url) {
        public static InlineButton callback(String text, String callbackData) {
            return new InlineButton(text, callbackData, null);
        }

        public static InlineButton link(String text, String url) {
            return new InlineButton(text, null, url);
        }
    }

    sealed interface TelegramSendResult {
        record Sent(long messageId) implements TelegramSendResult {}

        record NotModified() implements TelegramSendResult {}

        record RateLimited(int retryAfterSeconds) implements TelegramSendResult {}

        record TransientFailure(String reason) implements TelegramSendResult {}

        record PermanentFailure(int statusCode, String reason) implements TelegramSendResult {}
    }
}
