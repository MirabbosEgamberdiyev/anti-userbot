package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.util.Optional;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

public interface TelegramMembershipClient {

    /**
     * Empty when Telegram does not know the user in this chat.
     *
     * @throws uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException
     *     when Telegram did not answer the question
     */
    Optional<MembershipStatus> findMemberStatus(long chatId, long telegramUserId);
}
