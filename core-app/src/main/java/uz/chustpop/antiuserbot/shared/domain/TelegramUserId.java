package uz.chustpop.antiuserbot.shared.domain;

/** Strongly-typed Telegram user identifier. */
public record TelegramUserId(long value) {

    public TelegramUserId {
        if (value <= 0) {
            throw new IllegalArgumentException("Telegram user ID must be positive, got: " + value);
        }
    }
}
