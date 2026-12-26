package uz.chustpop.antiuserbot.shared.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * The Telegram supergroup the bot protects. It can be configured statically ({@code
 * TELEGRAM_MONITORED_GROUP_ID}) or linked at runtime by an admin from the bot itself after the bot
 * is promoted to administrator in a group; a runtime link takes precedence.
 */
public interface MonitoredGroupProvider {

    /** Current monitored chat id, or 0 when no group is linked yet. */
    long monitoredGroupId();

    default boolean isMonitored(long chatId) {
        long current = monitoredGroupId();
        return current != 0L && current == chatId;
    }

    Optional<LinkedGroup> linkedGroup();

    /** Chat id the watched group had before it became a supergroup, or 0. */
    default long formerChatId() {
        return 0L;
    }

    /**
     * @param since when the bot switched to this group from another one; null if it never did
     */
    record LinkedGroup(long chatId, String title, String source, Instant since) {

        public LinkedGroup(long chatId, String title, String source) {
            this(chatId, title, source, null);
        }
    }
}
