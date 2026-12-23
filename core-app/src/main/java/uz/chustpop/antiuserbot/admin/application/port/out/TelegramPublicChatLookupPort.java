package uz.chustpop.antiuserbot.admin.application.port.out;

import java.util.Optional;

public interface TelegramPublicChatLookupPort {

    Optional<PublicChatInfo> lookupPublicChat(String usernameOrHandle);

    record PublicChatInfo(long chatId, String username, String title, String sourceType) {}
}
