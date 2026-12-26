package uz.chustpop.antiuserbot.worker.tdlib;

import static org.assertj.core.api.Assertions.assertThat;

import it.tdlight.jni.TdApi;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** TDLib stays logged in without a connection, but then no external message arrives. */
class TelegramConnectionWatchTest {

    private static final Instant START = Instant.parse("2026-12-26T10:00:00Z");

    private final TelegramConnectionWatch watch = new TelegramConnectionWatch();

    @Test
    void lastingLossIsReportedAndEndsWithTheConnection() {
        watch.onState(new TdApi.ConnectionStateReady(), START);
        assertThat(watch.isLost(START.plusSeconds(3600))).isFalse();

        watch.onState(new TdApi.ConnectionStateConnecting(), START.plusSeconds(3600));
        watch.onState(new TdApi.ConnectionStateWaitingForNetwork(), START.plusSeconds(3700));
        assertThat(watch.isLost(START.plusSeconds(3800))).isFalse();
        assertThat(watch.isLost(START.plusSeconds(3901))).isTrue();

        watch.onState(new TdApi.ConnectionStateReady(), START.plusSeconds(4000));
        assertThat(watch.isLost(START.plusSeconds(9000))).isFalse();
    }

    @Test
    void shortReconnectsAreNotReported() {
        for (int i = 0; i < 10; i++) {
            Instant at = START.plusSeconds(i * 200L);
            watch.onState(new TdApi.ConnectionStateConnecting(), at);
            assertThat(watch.isLost(at.plusSeconds(60))).isFalse();
            watch.onState(new TdApi.ConnectionStateReady(), at.plusSeconds(61));
        }
    }
}
