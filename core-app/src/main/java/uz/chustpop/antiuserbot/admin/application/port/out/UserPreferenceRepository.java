package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.Optional;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;

public interface UserPreferenceRepository {

    Optional<BotLanguage> findLanguage(long telegramUserId);

    void saveLanguage(long telegramUserId, BotLanguage language, Instant now);
}
