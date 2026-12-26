package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/** A slow Telegram answer must not keep a database transaction open. */
class BanOutsideTransactionIT extends TelegramFlowTestSupport {

    @Test
    void adminIsNotCalledAStrangerWhenTelegramDoesNotAnswer() {
        UUID alertId = createDeliveredAlert(67901L, 67902L, 2901L);
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .willReturn(aResponse().withStatus(500)));

        postCallback(2902L, "cb-hiccup", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM admin_audit_log WHERE action ="
                                        + " 'UNAUTHORIZED_MODERATION_ATTEMPT'",
                                Integer.class))
                .isZero();
        TELEGRAM_MOCK.verify(
                postRequestedFor(urlPathEqualTo(API + "/answerCallbackQuery"))
                        .withRequestBody(containing("qayta bosing")));
        assertThat(resolution(alertId)).isEqualTo("OPEN");
    }

    private static final long LEAKER = 67002L;
    private static final int TELEGRAM_DELAY_MS = 2_000;

    @Test
    void noTransactionIsOpenWhileTelegramHandlesTheBanAndTheUnban() throws Exception {
        UUID alertId = createDeliveredAlert(67001L, LEAKER, 1700L);

        slowOk("/banChatMember");
        assertNoOpenTransactionDuring(
                "/banChatMember",
                () -> postCallback(1710L, "cb-1", 100001L, ALERT_MESSAGE_ID, ban(alertId)));
        assertThat(activeBans(LEAKER)).isEqualTo(1);
        assertThat(resolution(alertId)).isEqualTo("BANNED");

        slowOk("/unbanChatMember");
        String unban = callbackTokens.sign(alertId, CallbackAction.UNBAN);
        assertNoOpenTransactionDuring(
                "/unbanChatMember",
                () -> postCallback(1711L, "cb-2", 100001L, ALERT_MESSAGE_ID, unban));
        assertThat(activeBans(LEAKER)).isZero();
        assertThat(resolution(alertId)).isEqualTo("UNBANNED");
    }

    @Test
    void membershipUpdateCausedByTheBotsOwnUnbanIsNotTakenForAManualOne() throws Exception {
        UUID alertId = createDeliveredAlert(67021L, LEAKER, 1740L);
        postCallback(1750L, "cb-5", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        slowOk("/unbanChatMember");
        String unban = callbackTokens.sign(alertId, CallbackAction.UNBAN);

        CompletableFuture<Void> running =
                CompletableFuture.runAsync(
                        () -> postCallback(1751L, "cb-6", 100001L, ALERT_MESSAGE_ID, unban));
        Thread.sleep(TELEGRAM_DELAY_MS / 2);
        // Telegram reports the change before it answers the request that caused it.
        chatMember(
                1752L, LEAKER, "leaker", "kicked", "left", Instant.now().getEpochSecond() + 1);
        running.get();

        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT decided_by_actor FROM moderation_decisions"
                                        + " WHERE decision_type = 'UNBAN'",
                                String.class))
                .singleElement()
                .asString()
                .startsWith("@");
        TELEGRAM_MOCK.verify(
                postRequestedFor(urlPathEqualTo(API + "/answerCallbackQuery"))
                        .withRequestBody(containing("Bandan chiqarildi")));
        assertThat(activeBans(LEAKER)).isZero();
    }

    @Test
    void banInterruptedByACrashIsFinishedByTheNextPress() {
        UUID alertId = createDeliveredAlert(67011L, LEAKER, 1720L);
        // What a crash right after banChatMember leaves behind: a claim nobody finished.
        leaveUnfinishedBan(alertId, "now() + interval '1 minute'");
        jdbcTemplate.update(
                "UPDATE members SET membership_status = 'KICKED' WHERE telegram_user_id = ?",
                LEAKER);
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .withQueryParam("user_id", equalTo(String.valueOf(LEAKER)))
                        .willReturn(json("{\"ok\":true,\"result\":{\"status\":\"kicked\"}}")));

        postCallback(1730L, "cb-3", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        TELEGRAM_MOCK.verify(0, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));

        jdbcTemplate.update(
                "UPDATE moderation_decisions SET pending_until = now() - interval '1 second'");
        postCallback(1731L, "cb-4", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        TELEGRAM_MOCK.verify(1, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));
        TELEGRAM_MOCK.verify(
                postRequestedFor(urlPathEqualTo(API + "/answerCallbackQuery"))
                        .withRequestBody(containing("BAN bajarildi")));
        assertThat(activeBans(LEAKER)).isEqualTo(1);
        assertThat(resolution(alertId)).isEqualTo("BANNED");
    }

    @Test
    void banWhoseAnswerWasLostCanBeFinished() {
        UUID alertId = createDeliveredAlert(67031L, LEAKER, 1760L);
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/banChatMember"))
                        .willReturn(aResponse().withStatus(502)));
        postCallback(1770L, "cb-7", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        assertThat(resolution(alertId)).isEqualTo("OPEN");

        // Telegram had applied it after all.
        chatMember(
                1771L, LEAKER, "leaker", "member", "kicked", Instant.now().getEpochSecond());
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .withQueryParam("user_id", equalTo(String.valueOf(LEAKER)))
                        .willReturn(json("{\"ok\":true,\"result\":{\"status\":\"kicked\"}}")));
        stubOk("/banChatMember", "{\"ok\":true,\"result\":true}");
        postCallback(1772L, "cb-8", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        assertThat(resolution(alertId)).isEqualTo("BANNED");
        assertThat(activeBans(LEAKER)).isEqualTo(1);
    }

    private void leaveUnfinishedBan(UUID alertId, String pendingUntil) {
        jdbcTemplate.update(
                "INSERT INTO moderation_decisions (id, member_id, admin_alert_id, decision_type,"
                        + " decided_by_actor, is_active_ban, pending_until, decided_at,"
                        + " created_at, updated_at)"
                        + " SELECT gen_random_uuid(), member_id, id, 'BAN', '@admin', true, "
                        + pendingUntil
                        + ", now(), now(), now() FROM admin_alerts WHERE id = ?",
                alertId);
    }

    private static void slowOk(String path) {
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + path))
                        .willReturn(
                                json("{\"ok\":true,\"result\":true}")
                                        .withFixedDelay(TELEGRAM_DELAY_MS)));
    }

    private void assertNoOpenTransactionDuring(String path, Runnable action) throws Exception {
        CompletableFuture<Void> running = CompletableFuture.runAsync(action);
        Thread.sleep(TELEGRAM_DELAY_MS / 2);
        assertThat(running).as("%s is still being answered", path).isNotDone();
        Integer openTransactions =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity"
                                + " WHERE datname = current_database()"
                                + " AND state = 'idle in transaction'",
                        Integer.class);
        running.get();
        assertThat(openTransactions).as("open transactions during %s", path).isZero();
    }
}
