package uz.chustpop.antiuserbot.moderation.application.port.in;

public interface ManageWhitelistUseCase {

    boolean addToWhitelist(
            long telegramUserId, long actorTelegramId, String actorDisplayName, String reason);

    boolean removeFromWhitelist(long telegramUserId, long actorTelegramId, String actorDisplayName);
}
