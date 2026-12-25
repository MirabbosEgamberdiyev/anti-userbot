package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/** An alert must reach the admins even when its message, the token or the chat is broken. */
class AlertDeliveryIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 66002L;

    // ---------------------------------------------------------------- escalation

    @Test
    void escalationToCriticalSendsANewNotificationThatPointsToTheAlert() {
        createDeliveredAlert(66001L, LEAKER, 1600L);
        assertThat(sentMessages()).hasSize(1);

        leakAgain(1610L, AD_TWO);
        drainOutbox();

        List<String> sent = sentMessages();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1))
                .contains("CRITICAL")
                .contains("66002")
                .contains("\"message_id\":" + ALERT_MESSAGE_ID);
        TELEGRAM_MOCK.verify(1, postRequestedFor(urlPathEqualTo(API + "/editMessageText")));

        // The level does not rise any further: the alert is edited silently.
        leakAgain(1620L, AD_THREE);
        drainOutbox();
        assertThat(sentMessages()).hasSize(2);
    }

    @Test
    void newLeakOnAnAlertClosedAsFalsePositiveIsAnnounced() {
        UUID alertId = createDeliveredAlert(66011L, LEAKER, 1630L);
        postCallback(
                1640L,
                "cb-fp-reopen",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(alertId, CallbackAction.FALSE_POSITIVE));
        drainOutbox();
        int before = sentMessages().size();

        leakAgain(1641L, AD_TWO);
        drainOutbox();

        assertThat(sentMessages()).hasSize(before + 1);
    }

    // ---------------------------------------------------------------- broken delivery

    @Test
    void alertWhoseMessageWasDeletedIsSentAgain() {
        UUID alertId = createDeliveredAlert(66021L, LEAKER, 1650L);
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/editMessageText"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":400,\"description\":"
                                                        + "\"Bad Request: message to edit not"
                                                        + " found\"}")));
        stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7555}}");

        leakAgain(1660L, AD_TWO);
        drainOutbox();

        assertThat(sentMessages())
                .anySatisfy(
                        body -> assertThat(body).contains("Risk: CRITICAL").contains("callback"));
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT telegram_message_id FROM admin_alerts WHERE id = ?",
                                Long.class,
                                alertId))
                .isEqualTo(7555L);
        assertThat(failedTasks()).isZero();
    }

    @Test
    void alertRejectedBecauseOfTokenOrRightsIsDeliveredOnceTheyAreFixed() {
        for (int status : new int[] {401, 403}) {
            resetState();
            TELEGRAM_MOCK.stubFor(
                    post(urlPathEqualTo(API + "/sendMessage"))
                            .willReturn(
                                    aResponse()
                                            .withStatus(status)
                                            .withHeader("Content-Type", "application/json")
                                            .withBody("{\"ok\":false,\"error_code\":1}")));
            leakAgain(1670L, AD_ONE);
            // Far more rejections than the attempt limit of ordinary failures.
            for (int i = 0; i < 25; i++) {
                drainOutbox();
                makeWaitingTasksDue();
            }
            assertThat(failedTasks()).as("after HTTP %d", status).isZero();

            stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7777}}");
            makeWaitingTasksDue();
            drainOutbox();

            assertThat(
                            jdbcTemplate.queryForObject(
                                    "SELECT delivery_status FROM admin_alerts", String.class))
                    .isEqualTo("SENT");
        }
    }

    private void leakAgain(long updateId, String ad) {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(updateId, updateId, 66500L + updateId, "Vali", ad, nowSec - 600);
        ingest(updateId, LEAKER, ad, Instant.ofEpochSecond(nowSec - 300));
    }

    private void makeWaitingTasksDue() {
        jdbcTemplate.update(
                "UPDATE outbox_tasks SET available_at = now() - interval '1 second'"
                        + " WHERE status = 'PENDING'");
    }

    private Integer failedTasks() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_tasks WHERE status = 'FAILED'", Integer.class);
    }
}
