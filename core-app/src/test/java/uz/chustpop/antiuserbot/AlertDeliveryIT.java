package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/** An alert must reach the admins even when its message, the token or the chat is broken. */
class AlertDeliveryIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 66002L;

    @Autowired private ExecuteModerationDecisionUseCase moderation;
    @Autowired private MonitorWorkerHeartbeatUseCase heartbeats;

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

    @Test
    void alertDeliveredAfterTheBanOffersOnlyTheUnbanButton() {
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage")).willReturn(aResponse().withStatus(500)));
        leakAgain(1680L, AD_ONE);
        drainOutbox();
        moderation.execute(
                new ModerationCommand(
                        LEAKER,
                        null,
                        DecisionAction.BAN,
                        null,
                        "web-admin",
                        "ADMIN",
                        null,
                        false));
        TELEGRAM_MOCK.resetRequests();
        stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7888}}");
        makeWaitingTasksDue();
        drainOutbox();

        assertThat(sentMessages())
                .filteredOn(body -> body.contains("Risk: "))
                .singleElement()
                .asString()
                .contains("Bandan chiqarish")
                .doesNotContain("Kuzatishda qoldirish");
    }

    @Test
    void alertSurvivesALongTelegramOutage() {
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage")).willReturn(aResponse().withStatus(503)));
        leakAgain(1700L, AD_ONE);
        jdbcTemplate.update("UPDATE outbox_tasks SET attempts = 25 WHERE status = 'PENDING'");
        makeWaitingTasksDue();
        drainOutbox();
        assertThat(failedTasks()).isZero();

        TELEGRAM_MOCK.resetRequests();
        stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7777}}");
        makeWaitingTasksDue();
        drainOutbox();

        assertThat(sentMessages()).anySatisfy(body -> assertThat(body).contains("Risk: "));
    }

    @Test
    void workerWarningWaitsUntilTelegramAcceptsMessages() {
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage")).willReturn(aResponse().withStatus(403)));
        heartbeats.recordHeartbeat("worker-1", "AUTH_REQUIRED", 1, "WAIT_CODE", "kod kutilmoqda");
        drainOutbox();
        assertThat(failedTasks()).isZero();

        TELEGRAM_MOCK.resetRequests();
        stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7778}}");
        makeWaitingTasksDue();
        drainOutbox();

        assertThat(sentMessages()).anySatisfy(b -> assertThat(b).contains("kuzatuv to'xtadi"));
    }

    @Test
    void sourceTheWorkerCannotOpenIsReportedOncePerFailure() {
        long chatId =
                jdbcTemplate.queryForObject(
                        "SELECT telegram_chat_id FROM external_sources LIMIT 1", Long.class);
        heartbeats.recordUnopenedSources(List.of(chatId));
        heartbeats.recordUnopenedSources(List.of(chatId));
        drainOutbox();
        assertThat(sentMessages()).hasSize(1);
        assertThat(sentMessages().getFirst()).contains("@raqobat_taxi");

        heartbeats.recordUnopenedSources(List.of());
        heartbeats.recordUnopenedSources(List.of(chatId));
        drainOutbox();
        assertThat(sentMessages()).hasSize(2);
    }

    @Test
    void botRemovalIsReportedAfterADatabaseFailureInTheMiddle() {
        String update =
                """
                {"update_id": 2990, "my_chat_member": {
                  "chat": {"id": %d, "type": "supergroup", "title": "Guruh"},
                  "from": {"id": 5, "is_bot": false, "first_name": "X"}, "date": 1,
                  "old_chat_member": {"status": "administrator", "user": {"id": 1}},
                  "new_chat_member": {"status": "kicked", "user": {"id": 1}}}}
                """
                        .formatted(MONITORED_GROUP_ID);
        // The update can be marked as processed, but the warning cannot be stored.
        jdbcTemplate.execute("ALTER TABLE outbox_tasks RENAME TO outbox_tasks_away");
        try {
            assertThatThrownBy(() -> postWebhook(update)).isInstanceOf(AssertionError.class);
        } finally {
            jdbcTemplate.execute("ALTER TABLE outbox_tasks_away RENAME TO outbox_tasks");
        }

        postWebhook(update);
        drainOutbox();

        assertThat(sentMessages()).anySatisfy(b -> assertThat(b).contains("chiqarildi"));
    }

    @Test
    void everyLoginStepOfTheWorkerIsAnnouncedOnce() {
        heartbeats.recordHeartbeat("worker-1", "AUTH_REQUIRED", 1, "WAIT_CODE", "kod kutilmoqda");
        heartbeats.recordHeartbeat("worker-1", "AUTH_REQUIRED", 1, "WAIT_CODE", "kod kutilmoqda");
        drainOutbox();
        int before = sentMessages().size();

        heartbeats.recordHeartbeat("worker-1", "AUTH_REQUIRED", 1, "WAIT_PASSWORD", "2FA parol");
        heartbeats.recordHeartbeat("worker-1", "AUTH_REQUIRED", 1, "WAIT_PASSWORD", "2FA parol");
        drainOutbox();

        assertThat(sentMessages()).hasSize(before + 1);
    }

    @Test
    void heartbeatOfAWorkerKnownSinceAnOldVersionIsAccepted() {
        heartbeats.recordHeartbeat("worker-1", "UP", 1);
        // Rows older than migration V6 have no value here.
        jdbcTemplate.update("UPDATE worker_heartbeats SET status_changed_at = NULL");

        heartbeats.recordHeartbeat("worker-1", "UP", 2);

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT active_sources_count FROM worker_heartbeats",
                                Integer.class))
                .isEqualTo(2);
    }

    @Test
    void alertWaitsWhileTheBotMayNotWriteInTheAdminChat() {
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":400,"
                                                        + "\"description\":\"Bad Request: not"
                                                        + " enough rights to send text messages"
                                                        + " to the chat\"}")));

        leakAgain(1720L, AD_ONE);
        drainOutbox();

        assertThat(failedTasks()).isZero();
    }

    @Test
    void workerThatStaysDownWhileSendingHeartbeatsIsReportedOnce() {
        heartbeats.recordHeartbeat("worker-1", "UP", 1);
        heartbeats.recordHeartbeat("worker-1", "DOWN", 1, "CLOSED", "qayta ulanmoqda");
        drainOutbox();
        assertThat(sentMessages()).isEmpty();

        jdbcTemplate.update(
                "UPDATE worker_heartbeats SET status_changed_at = now() - interval '1 hour'");
        heartbeats.recordHeartbeat("worker-1", "DOWN", 1, "CLOSED", "qayta ulanmoqda");
        heartbeats.recordHeartbeat("worker-1", "DOWN", 1, "CLOSED", "qayta ulanmoqda");
        drainOutbox();

        assertThat(sentMessages()).singleElement().asString().contains("kuzatuv to'xtadi");
    }

    @Test
    void waitingAlertFollowsTheAdminChatToItsNewId() {
        UUID alertId = createDeliveredAlert(66031L, LEAKER, 1690L);
        jdbcTemplate.update("UPDATE admin_alerts SET admin_chat_id = -42");
        stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7999}}");

        leakAgain(1695L, AD_TWO);
        drainOutbox();

        assertThat(sentMessages())
                .anySatisfy(body -> assertThat(body).contains("Risk: CRITICAL"))
                .noneSatisfy(body -> assertThat(body).contains("\"chat_id\":-42"));
        TELEGRAM_MOCK.verify(0, postRequestedFor(urlPathEqualTo(API + "/editMessageText")));
        postCallback(1696L, "cb-moved", 100001L, 7999L, ban(alertId));
        assertThat(resolution(alertId)).isEqualTo("BANNED");
    }

    @Test
    void lateEditOfADecisionKeepsTheButtonsOfAReopenedAlert() {
        UUID alertId = createDeliveredAlert(66091L, LEAKER, 1790L);
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/editMessageText"))
                        .willReturn(aResponse().withStatus(500)));
        postCallback(
                1791L,
                "cb-late",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(alertId, CallbackAction.FALSE_POSITIVE));
        drainOutbox();
        jdbcTemplate.update(
                "UPDATE outbox_tasks SET available_at = now() + interval '5 minutes'"
                        + " WHERE status = 'PENDING'");

        // Telegram answers again and the member leaks before the old edit is retried.
        stubOk("/editMessageText", "{\"ok\":true,\"result\":{\"message_id\":1}}");
        leakAgain(1792L, AD_TWO);
        drainOutbox();
        assertThat(resolution(alertId)).isEqualTo("OPEN");
        makeWaitingTasksDue();
        drainOutbox();

        List<ServeEvent> edits =
                TELEGRAM_MOCK.getAllServeEvents().stream()
                        .filter(e -> e.getRequest().getUrl().endsWith("/editMessageText"))
                        .toList();
        // Newest first.
        assertThat(edits.getFirst().getRequest().getBodyAsString())
                .contains("Kuzatishda qoldirish");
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
