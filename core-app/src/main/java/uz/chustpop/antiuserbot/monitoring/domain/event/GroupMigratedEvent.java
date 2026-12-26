package uz.chustpop.antiuserbot.monitoring.domain.event;

/** Telegram turned the watched group into a supergroup, which gave it a new chat id. */
public record GroupMigratedEvent(long oldChatId, long newChatId, String title) {}
