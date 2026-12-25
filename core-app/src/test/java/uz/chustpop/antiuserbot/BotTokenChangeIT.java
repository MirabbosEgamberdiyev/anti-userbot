package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.monitoring.application.usecase.BotIdentityService;

/** Update ids are counted per bot, so state kept for one bot must not be applied to another. */
class BotTokenChangeIT extends TelegramFlowTestSupport {

    @Autowired private BotIdentityService botIdentity;
    @Autowired private BotRuntimeStateRepository runtimeState;

    @Test
    void anotherBotStartsWithoutTheOffsetAndSeenUpdatesOfThePreviousOne() {
        botIdentity.bindTo("111:old-secret");
        runtimeState.savePollingNextOffset(900_000L, Instant.now());
        sendGroupMessage(1400L, 1400L, 64001L, "Ali", "Salom", Instant.now().getEpochSecond());

        botIdentity.bindTo("222:new-secret");

        assertThat(runtimeState.findPollingNextOffset()).isEmpty();
        sendGroupMessage(1400L, 1401L, 64002L, "Vali", "Salom", Instant.now().getEpochSecond());
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM group_messages", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void rotatingTheSecretOfTheSameBotKeepsItsState() {
        botIdentity.bindTo("111:old-secret");
        runtimeState.savePollingNextOffset(900_000L, Instant.now());

        botIdentity.bindTo("111:rotated-secret");

        assertThat(runtimeState.findPollingNextOffset()).contains(900_000L);
    }
}
