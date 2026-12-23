package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.util.Optional;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

public interface TelegramMembershipClient {

    Optional<MembershipStatus> findMemberStatus(long chatId, long telegramUserId);
}
