package uz.chustpop.antiuserbot.shared.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves actively monitored Telegram groups and channels. Supports both the legacy primary
 * monitored group ({@code TELEGRAM_MONITORED_GROUP_ID} / runtime link) and multi-tenant {@code
 * monitored_chats} rows whose status is {@code ACTIVE}.
 */
public interface MonitoredGroupProvider {

    /** Current primary monitored chat id, or 0 when no primary group is linked yet. */
    long monitoredGroupId();

    default boolean isMonitored(long chatId) {
        long current = monitoredGroupId();
        return current != 0L && current == chatId;
    }

    /** Returns the {@code monitored_chats.id} for an ACTIVE chat, or empty if not active. */
    default Optional<UUID> resolveActiveChatId(long telegramChatId) {
        return Optional.empty();
    }

    /** Returns the primary active {@code monitored_chats.id}, if any. */
    default Optional<UUID> primaryMonitoredChatId() {
        long primary = monitoredGroupId();
        return primary != 0L ? resolveActiveChatId(primary) : Optional.empty();
    }

    /** Resolves {@code monitored_chats.id} back to its Telegram chat ID. */
    default Optional<Long> findTelegramChatId(UUID monitoredChatId) {
        return Optional.empty();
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
