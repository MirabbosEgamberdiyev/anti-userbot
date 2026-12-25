package uz.chustpop.antiuserbot.alerting.application.port.in;

import java.util.List;
import java.util.Optional;

/**
 * Messages from the bot to admins. Sends go through the transactional outbox (retries, 429
 * handling, global rate limit); callback answers and deletes are immediate.
 */
public interface AdminNotificationPort {

    void sendToAdminChat(String text);

    /** A security warning: kept until delivered even while Telegram rejects the token or chat. */
    void sendWarningToAdminChat(String text);

    void sendToChat(long chatId, String text);

    void sendToChat(long chatId, String text, List<List<NoticeButton>> buttons);

    void answerCallback(String callbackQueryId, String text, boolean showAlert);

    boolean deleteMessage(long chatId, long messageId);

    OutboxSnapshot outboxSnapshot();

    /** Digest of MEDIUM-risk members for the last 24 hours, if any. */
    Optional<String> digestText();

    record NoticeButton(String text, String callbackData, String url) {
        public static NoticeButton callback(String text, String callbackData) {
            return new NoticeButton(text, callbackData, null);
        }

        public static NoticeButton link(String text, String url) {
            return new NoticeButton(text, null, url);
        }
    }

    record OutboxSnapshot(
            long pending, long processing, long failedLast24h, long oldestPendingSeconds) {}
}
