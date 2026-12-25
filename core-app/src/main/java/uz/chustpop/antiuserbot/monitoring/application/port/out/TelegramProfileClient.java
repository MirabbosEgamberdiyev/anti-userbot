package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.util.Optional;

public interface TelegramProfileClient {

    /**
     * Whether the user has a profile photo the bot can see; empty when Telegram did not answer. A
     * photo hidden by the user's privacy settings counts as missing.
     */
    Optional<Boolean> hasProfilePhoto(long telegramUserId);
}
