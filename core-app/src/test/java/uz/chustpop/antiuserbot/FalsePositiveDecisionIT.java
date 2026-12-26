package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/** "Xato" closes the evidence it was pressed on; only later A1/A3 evidence may alert again. */
class FalsePositiveDecisionIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 62002L;

    @Autowired private ExecuteModerationDecisionUseCase moderation;
    @Autowired private ManageWhitelistUseCase whitelist;

    @Test
    void weakSignalAfterFalsePositiveDoesNotReopenTheOldLeak() {
        UUID alertId = createDeliveredAlert(62001L, LEAKER, 1200L);
        postCallback(1210L, "cb-fp", 100001L, ALERT_MESSAGE_ID, falsePositive(alertId));
        assertThat(resolution(alertId)).isEqualTo("FALSE_POSITIVE");

        // A new C1/C2-type signal: the member rejoins with an empty profile.
        long nowSec = Instant.now().getEpochSecond();
        chatMember(1211L, LEAKER, "x", "member", "left", nowSec - 20);
        joinWithoutUsername(1212L, LEAKER, nowSec - 10);

        assertThat(evidenceCount(LEAKER)).isGreaterThan(1);
        assertThat(resolution(alertId)).isEqualTo("FALSE_POSITIVE");
        assertThat(currentRisk(LEAKER).get("risk_level")).isEqualTo("LOW");
    }

    @Test
    void newLeakAfterFalsePositiveAlertsAndIsJudgedOnItsOwn() {
        UUID alertId = createDeliveredAlert(62011L, LEAKER, 1220L);
        postCallback(1230L, "cb-fp2", 100001L, ALERT_MESSAGE_ID, falsePositive(alertId));

        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1231L, 1231L, 62012L, "Vali", AD_TWO, nowSec - 600);
        ingest(2231L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));

        assertThat(resolution(alertId)).isEqualTo("OPEN");
        // One leak since the decision is HIGH; counting the dismissed one would make it CRITICAL.
        assertThat(currentRisk(LEAKER).get("risk_level")).isEqualTo("HIGH");
    }

    @Test
    void decisionAboutOneMemberCannotCloseTheAlertOfAnother() {
        UUID alertId = createDeliveredAlert(62015L, LEAKER, 1235L);

        DecisionResult result =
                moderation.execute(
                        new ModerationCommand(
                                62015L,
                                alertId,
                                DecisionAction.FALSE_POSITIVE,
                                100001L,
                                "admin",
                                "ADMIN",
                                null,
                                false));

        assertThat(result.applied()).isFalse();
        assertThat(resolution(alertId)).isEqualTo("OPEN");
    }

    @Test
    void falsePositiveEndsAnEarlierMuteOfTheMember() {
        UUID watched = createDeliveredAlert(62021L, LEAKER, 1240L);
        postCallback(
                1250L,
                "cb-w",
                100001L,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(watched, CallbackAction.WATCH));
        // Days later the member is cleared in the web panel, which names no alert.
        jdbcTemplate.update(
                "UPDATE admin_alerts SET window_expires_at = now() - interval '1 hour',"
                        + " alert_window = alert_window - 90000");
        moderation.execute(
                new ModerationCommand(
                        LEAKER,
                        null,
                        DecisionAction.FALSE_POSITIVE,
                        null,
                        "web-admin",
                        "ADMIN",
                        null,
                        false));

        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1251L, 1251L, 62022L, "Vali", AD_TWO, nowSec - 600);
        ingest(2251L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM admin_alerts WHERE resolution_status ="
                                        + " 'OPEN'",
                                Integer.class))
                .isEqualTo(1);
    }

    @Test
    void leakAfterWhitelistingInsideTheAlertWindowIsAnnounced() {
        UUID alertId = createDeliveredAlert(62031L, LEAKER, 1260L);
        whitelist.addToWhitelist(LEAKER, 100001L, "admin", "tanish");
        drainOutbox();
        assertThat(resolution(alertId)).isEqualTo("FALSE_POSITIVE");
        int before = sentMessages().size();

        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1261L, 1261L, 62032L, "Vali", AD_TWO, nowSec - 600);
        ingest(2261L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));
        drainOutbox();

        // An edited message alone would not notify anybody.
        assertThat(sentMessages()).hasSize(before + 1);
    }

    private String falsePositive(UUID alertId) {
        return callbackTokens.sign(alertId, CallbackAction.FALSE_POSITIVE);
    }

    private Integer evidenceCount(long telegramUserId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM evidence e JOIN members m ON m.id = e.member_id"
                        + " WHERE m.telegram_user_id = ?",
                Integer.class,
                telegramUserId);
    }

    private Map<String, Object> currentRisk(long telegramUserId) {
        return jdbcTemplate.queryForMap(
                "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id"
                        + " WHERE m.telegram_user_id = ? AND r.is_current",
                telegramUserId);
    }
}
