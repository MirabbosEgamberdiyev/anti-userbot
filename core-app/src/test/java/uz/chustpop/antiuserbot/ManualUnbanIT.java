package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A ban lifted by hand in Telegram must not block the next ban of the same member. */
class ManualUnbanIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 63002L;

    @Test
    void memberUnbannedByHandInTelegramIsAlertedAboutAndCanBeBannedAgain() {
        UUID alertId = createDeliveredAlert(63001L, LEAKER, 1300L);
        postCallback(1310L, "cb-ban-1", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        assertThat(resolution(alertId)).isEqualTo("BANNED");
        long nowSec = Instant.now().getEpochSecond();
        chatMember(1311L, LEAKER, "leaker", "member", "kicked", nowSec);

        // The owner lifts the ban in the Telegram client and the member joins again.
        chatMember(1312L, LEAKER, "leaker", "kicked", "left", nowSec + 1);
        joinMember(1313L, LEAKER, "leaker", nowSec + 2);
        sendGroupMessage(1314L, 1314L, 63003L, "Vali", AD_TWO, nowSec - 600);
        ingest(2314L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));
        assertThat(resolution(alertId)).isEqualTo("OPEN");

        postCallback(1315L, "cb-ban-2", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        TELEGRAM_MOCK.verify(2, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));
        assertThat(activeBans(LEAKER)).isEqualTo(1);
        assertThat(resolution(alertId)).isEqualTo("BANNED");
        assertThat(status(LEAKER)).isEqualTo("KICKED");
        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT decision_type FROM moderation_decisions ORDER BY id",
                                String.class))
                .containsExactly("BAN", "UNBAN", "BAN");
    }

    @Test
    void manualUnbanTheBotNeverHeardAboutDoesNotBlockTheNextBan() {
        UUID alertId = createDeliveredAlert(63021L, LEAKER, 1340L);
        postCallback(1350L, "cb-ban-5", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        jdbcTemplate.update(
                "UPDATE moderation_decisions SET decided_at = decided_at - interval '10 minutes'");

        // No chat_member update arrived, but getChatMember says the member is in the group.
        postCallback(1351L, "cb-ban-6", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        TELEGRAM_MOCK.verify(2, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));
        assertThat(activeBans(LEAKER)).isEqualTo(1);
    }

    @Test
    void refusedBanAfterAnUnheardManualUnbanDoesNotKeepTheAlertClosed() {
        UUID alertId = createDeliveredAlert(63031L, LEAKER, 1360L);
        postCallback(1361L, "cb-ban-7", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        jdbcTemplate.update(
                "UPDATE moderation_decisions SET decided_at = decided_at - interval '10 minutes'");
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/banChatMember"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withBody("{\"ok\":false,\"error_code\":400}")));
        postCallback(1362L, "cb-ban-8", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        // Nobody is banned now, so the alert must not say so: it would silence new leaks.
        assertThat(activeBans(LEAKER)).isZero();
        assertThat(resolution(alertId)).isEqualTo("UNBANNED");
    }

    @Test
    void secondPressWhileTheBanIsInForceDoesNotBanTwice() {
        UUID alertId = createDeliveredAlert(63011L, LEAKER, 1320L);
        postCallback(1330L, "cb-ban-3", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        stubMemberStatus("kicked");
        postCallback(1331L, "cb-ban-4", 100002L, ALERT_MESSAGE_ID, ban(alertId));

        TELEGRAM_MOCK.verify(1, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));
        assertThat(activeBans(LEAKER)).isEqualTo(1);
    }
}
