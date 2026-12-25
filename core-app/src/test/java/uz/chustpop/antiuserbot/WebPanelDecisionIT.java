package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/** The web panel names the member, not the alert; the decision must reach the alert anyway. */
class WebPanelDecisionIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 69002L;

    @Autowired private ExecuteModerationDecisionUseCase moderation;

    @Test
    void memberUnbannedInThePanelIsAlertedAboutAgain() {
        UUID alertId = createDeliveredAlert(69001L, LEAKER, 1900L);
        postCallback(1910L, "cb-w1", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        stubOk("/unbanChatMember", "{\"ok\":true,\"result\":true}");
        decide(DecisionAction.UNBAN);
        assertThat(resolution(alertId)).isEqualTo("UNBANNED");

        long nowSec = Instant.now().getEpochSecond();
        joinMember(1911L, LEAKER, "leaker", nowSec);
        drainOutbox();
        int before = sentMessages().size();
        sendGroupMessage(1912L, 1912L, 69003L, "Vali", AD_TWO, nowSec - 600);
        ingest(1912L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));
        drainOutbox();

        assertThat(sentMessages()).hasSize(before + 1);
    }

    @Test
    void watchFromThePanelMutesTheAlert() {
        UUID alertId = createDeliveredAlert(69011L, LEAKER, 1920L);

        decide(DecisionAction.WATCH);

        assertThat(resolution(alertId)).isEqualTo("WATCHING");
    }

    @Test
    void watchFromThePanelMutesAfterTheAlertWindowToo() {
        UUID alertId = createDeliveredAlert(69021L, LEAKER, 1930L);
        jdbcTemplate.update(
                "UPDATE admin_alerts SET window_expires_at = now() - interval '1 hour'");

        decide(DecisionAction.WATCH);

        assertThat(resolution(alertId)).isEqualTo("WATCHING");
    }

    @Test
    void falsePositiveFromThePanelClosesTheAlert() {
        UUID alertId = createDeliveredAlert(69031L, LEAKER, 1940L);

        decide(DecisionAction.FALSE_POSITIVE);

        assertThat(resolution(alertId)).isEqualTo("FALSE_POSITIVE");
    }

    @Test
    void staleButtonDoesNotReopenABannedAlert() {
        UUID alertId = createDeliveredAlert(69041L, LEAKER, 1950L);
        postCallback(1960L, "cb-w2", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        // The other admin still sees the old keyboard.
        postCallback(
                1961L,
                "cb-w3",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(alertId, CallbackAction.FALSE_POSITIVE));
        postCallback(
                1962L,
                "cb-w4",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(alertId, CallbackAction.WATCH));

        assertThat(resolution(alertId)).isEqualTo("BANNED");
        assertThat(activeBans(LEAKER)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM whitelist", Integer.class))
                .isZero();
    }

    @Test
    void banEndsAnEarlierMuteOfTheMember() {
        UUID watched = createDeliveredAlert(69051L, LEAKER, 1970L);
        decide(DecisionAction.WATCH);
        jdbcTemplate.update(
                "UPDATE admin_alerts SET window_expires_at = now() - interval '1 hour',"
                        + " alert_window = alert_window - 90000, risk_level = 'CRITICAL'");
        stubOk("/banChatMember", "{\"ok\":true,\"result\":true}");
        stubOk("/unbanChatMember", "{\"ok\":true,\"result\":true}");
        decide(DecisionAction.BAN);
        decide(DecisionAction.UNBAN);

        long nowSec = Instant.now().getEpochSecond();
        joinMember(1971L, LEAKER, "leaker", nowSec);
        sendGroupMessage(1972L, 1972L, 69052L, "Vali", AD_TWO, nowSec - 600);
        ingest(1972L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM admin_alerts WHERE id <> ?",
                                Integer.class,
                                watched))
                .isEqualTo(1);
    }

    @Test
    void banAndUnbanFromAnOlderAlertReachTheCurrentOne() {
        UUID older = createDeliveredAlert(69061L, LEAKER, 1980L);
        UUID current = newerAlert(older, 69062L, 1981L);

        postCallback(1982L, "cb-w5", 100001L, ALERT_MESSAGE_ID, ban(older));
        assertThat(resolution(current)).isEqualTo("BANNED");
        stubOk("/unbanChatMember", "{\"ok\":true,\"result\":true}");
        postCallback(
                1983L,
                "cb-w6",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(older, CallbackAction.UNBAN));

        // Anything but UNBANNED would keep the member's next leak silent.
        assertThat(resolution(older)).isEqualTo("UNBANNED");
        assertThat(resolution(current)).isEqualTo("UNBANNED");
    }

    @Test
    void watchFromAnOlderAlertMutesAtTheCurrentLevel() {
        UUID older = createDeliveredAlert(69071L, LEAKER, 1984L);
        UUID current = newerAlert(older, 69072L, 1985L);

        postCallback(
                1986L,
                "cb-w7",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(older, CallbackAction.WATCH));

        assertThat(resolution(current)).isEqualTo("WATCHING");
    }

    @Test
    void watchAfterALateUnbanFromThePanelIsApplied() {
        UUID alertId = createDeliveredAlert(69081L, LEAKER, 1990L);
        postCallback(1991L, "cb-w8", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        jdbcTemplate.update(
                "UPDATE admin_alerts SET window_expires_at = now() - interval '1 hour'");
        stubOk("/unbanChatMember", "{\"ok\":true,\"result\":true}");

        decide(DecisionAction.UNBAN);
        assertThat(resolution(alertId)).isEqualTo("UNBANNED");
        decide(DecisionAction.WATCH);
        assertThat(resolution(alertId)).isEqualTo("WATCHING");
    }

    /** The member leaks again after the 24 h window of the first alert. */
    private UUID newerAlert(UUID older, long poster, long updateId) {
        jdbcTemplate.update(
                "UPDATE admin_alerts SET window_expires_at = now() - interval '1 hour',"
                        + " alert_window = alert_window - 90000");
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(updateId, updateId, poster, "Vali", AD_TWO, nowSec - 600);
        ingest(updateId, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));
        drainOutbox();
        return jdbcTemplate.queryForObject(
                "SELECT id FROM admin_alerts WHERE id <> ?", UUID.class, older);
    }

    private void decide(DecisionAction action) {
        assertThat(
                        moderation
                                .execute(
                                        new ModerationCommand(
                                                LEAKER,
                                                null,
                                                action,
                                                null,
                                                "web-admin",
                                                "ADMIN",
                                                null,
                                                false))
                                .applied())
                .isTrue();
    }
}
