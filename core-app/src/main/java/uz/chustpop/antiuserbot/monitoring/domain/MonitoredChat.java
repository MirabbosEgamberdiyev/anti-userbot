package uz.chustpop.antiuserbot.monitoring.domain;

import java.time.Instant;
import java.util.UUID;

/** Represents a Telegram group, supergroup, or channel registered in {@code monitored_chats}. */
public record MonitoredChat(
        UUID id,
        long telegramChatId,
        String chatType,
        String title,
        String username,
        MonitoredChatStatus status,
        Long requestedByTelegramId,
        String requestedByUsername,
        String requestedByName,
        Long approvedByTelegramId,
        Instant approvedAt,
        Instant rejectedUntil,
        Long alertChatId,
        boolean botIsAdmin,
        boolean botCanBan,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public boolean isActive() {
        return status == MonitoredChatStatus.ACTIVE;
    }
}
