package uz.chustpop.antiuserbot.moderation.application.port.out;

import java.time.Instant;

public interface TelegramModerationClient {

    /**
     * @throws ModerationGatewayException when Telegram rejects the call or cannot be reached
     */
    void banChatMember(long chatId, long telegramUserId);

    /** Bans permanently when {@code untilDate} is null, or until {@code untilDate} otherwise. */
    default void banChatMember(long chatId, long telegramUserId, Instant untilDate) {
        banChatMember(chatId, telegramUserId);
    }

    /**
     * @throws ModerationGatewayException when Telegram rejects the call or cannot be reached
     */
    void unbanChatMember(long chatId, long telegramUserId);

    /**
     * Mutes ({@code canSendMessages = false}) or unmutes ({@code canSendMessages = true}) a member
     * via Telegram {@code restrictChatMember}.
     */
    default void restrictChatMember(
            long chatId, long telegramUserId, boolean canSendMessages, Instant untilDate) {}

    /** Best effort: failures are logged, never thrown. */
    void answerCallbackQuery(String callbackQueryId, String text, boolean showAlert);

    /** A moderation call failed; {@link #getMessage()} is safe to show to an admin. */
    class ModerationGatewayException extends RuntimeException {

        private final boolean outcomeUnknown;

        public ModerationGatewayException(String safeMessage, boolean outcomeUnknown) {
            super(safeMessage);
            this.outcomeUnknown = outcomeUnknown;
        }

        /** No answer or a server error: Telegram may have applied the request anyway. */
        public boolean outcomeUnknown() {
            return outcomeUnknown;
        }
    }
}
