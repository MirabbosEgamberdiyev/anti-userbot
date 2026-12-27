package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

class TelegramWebhookControllerTest {

    private TelegramUpdateDispatcher dispatcher;
    private TelegramWebhookController controller;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        dispatcher = mock(TelegramUpdateDispatcher.class);
        meterRegistry = new SimpleMeterRegistry();
        AntiUserbotProperties props =
                new AntiUserbotProperties(
                        new AntiUserbotProperties.TelegramProperties(
                                "http://localhost",
                                "t",
                                "hook-secret",
                                -1001L,
                                -1002L,
                                List.of(1L),
                                List.of(1L),
                                1000L,
                                null,
                                false,
                                null,
                                false,
                                ""),
                        null,
                        null,
                        null,
                        null);
        controller =
                new TelegramWebhookController(
                        dispatcher, props, new UpdateFailureTracker(meterRegistry));
    }

    private static TelegramUpdatePayload update(long id) {
        return new TelegramUpdatePayload(id, null, null, null, null, null, null, null);
    }

    @Test
    void rejectsMissingOrWrongSecretWithoutDispatching() {
        assertThat(controller.handleWebhook(null, update(1)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.handleWebhook("nope", update(1)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(dispatcher, never()).dispatch(any());
    }

    @Test
    void missingBodyOrUpdateIdIsBadRequest() {
        assertThat(controller.handleWebhook("hook-secret", null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void processingFailureReturns500SoTelegramRedeliversThenGivesUpWith200() {
        doThrow(new IllegalStateException("db down")).when(dispatcher).dispatch(any());

        for (int i = 1; i < UpdateFailureTracker.MAX_ATTEMPTS; i++) {
            assertThat(controller.handleWebhook("hook-secret", update(42)).getStatusCode())
                    .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        // Poison update: acknowledged so Telegram stops redelivering and the queue moves on.
        assertThat(controller.handleWebhook("hook-secret", update(42)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        meterRegistry
                                .get("telegram_update_failures_total")
                                .tag("channel", "webhook")
                                .tag("outcome", "dropped")
                                .counter()
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    void databaseOutageIsAnsweredWith500UntilTelegramCanDeliverTheUpdate() {
        doThrow(new CannotCreateTransactionException("no connection"))
                .when(dispatcher)
                .dispatch(any());

        for (int i = 0; i < UpdateFailureTracker.MAX_ATTEMPTS * 3; i++) {
            assertThat(controller.handleWebhook("hook-secret", update(43)).getStatusCode())
                    .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @Test
    void successAfterTransientFailureResetsTheAttemptCounter() {
        doThrow(new IllegalStateException("blip"))
                .doNothing()
                .doThrow(new IllegalStateException("blip again"))
                .when(dispatcher)
                .dispatch(any());

        assertThat(controller.handleWebhook("hook-secret", update(7)).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(controller.handleWebhook("hook-secret", update(7)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(controller.handleWebhook("hook-secret", update(7)).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        doNothing().when(dispatcher).dispatch(any());
    }
}
