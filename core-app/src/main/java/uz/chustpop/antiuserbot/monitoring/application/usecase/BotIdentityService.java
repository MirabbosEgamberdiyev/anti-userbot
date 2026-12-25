package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

/**
 * Update ids are counted per bot. When the token starts to belong to another bot, the saved polling
 * offset and the list of seen updates would silently hide that bot's updates, so they are dropped.
 * Runs while beans are created, before polling or the webhook accepts anything.
 */
@Service
public class BotIdentityService implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(BotIdentityService.class);

    private final BotRuntimeStateRepository runtimeStateRepository;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public BotIdentityService(
            BotRuntimeStateRepository runtimeStateRepository,
            AntiUserbotProperties properties,
            Clock clock) {
        this.runtimeStateRepository = runtimeStateRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void afterPropertiesSet() {
        bindTo(properties.telegram().botToken());
    }

    public void bindTo(String botToken) {
        Optional<Long> botId = botIdOf(botToken);
        if (botId.isEmpty()) {
            return;
        }
        Optional<Long> previous = runtimeStateRepository.findBotId();
        if (previous.equals(botId)) {
            return;
        }
        if (previous.isPresent()) {
            log.warn(
                    "Bot changed from id={} to id={}; dropping the old bot's update progress",
                    previous.get(),
                    botId.get());
            runtimeStateRepository.switchBot(botId.get(), clock.instant());
        } else {
            runtimeStateRepository.saveBotId(botId.get(), clock.instant());
        }
    }

    /** A token is {@code <bot id>:<secret>}. */
    private static Optional<Long> botIdOf(String botToken) {
        if (botToken == null || !botToken.matches("\\d{1,18}:.+")) {
            return Optional.empty();
        }
        return Optional.of(Long.parseLong(botToken.substring(0, botToken.indexOf(':'))));
    }
}
