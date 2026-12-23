package uz.chustpop.antiuserbot.shared.domain;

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

    record LinkedGroup(long chatId, String title, String source) {}
}
