package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Leaks whose author is not a member of the group are reported per source, not per member. */
class SourceLeakNoticeIT extends TelegramFlowTestSupport {

    @Test
    void leakPostedAnonymouslyByAChannelIsReportedOncePerSourceWithoutABanButton() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1000L, 1000L, 60001L, "Ali", AD_ONE, nowSec - 600);
        sendGroupMessage(1001L, 1001L, 60002L, "Vali", AD_TWO, nowSec - 600);

        ingest(2000L, null, AD_ONE, Instant.ofEpochSecond(nowSec - 300));
        ingest(2001L, null, AD_TWO, Instant.ofEpochSecond(nowSec - 290));
        drainOutbox();

        List<String> sent = sentMessages();
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst())
                .contains("@raqobat_taxi")
                .contains("https://t.me/raqobat_taxi/2000")
                .doesNotContain("callback_data");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM admin_alerts", Integer.class))
                .isZero();
    }

    @Test
    void leakPostedByAnAccountOutsideTheGroupNamesTheAccountAndTheOriginalAuthor() {
        stubMemberStatus("left");
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1010L, 1010L, 60011L, "Ali", AD_ONE, nowSec - 600);

        ingest(2010L, 60012L, AD_ONE, Instant.ofEpochSecond(nowSec - 300));
        drainOutbox();

        List<String> sent = sentMessages();
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst())
                .contains("@leak60012")
                .contains("60012")
                .contains("Ali")
                .doesNotContain("callback_data");
    }

    @Test
    void sourceThatStartsFastCopyingIsReportedOnceMoreInsideTheQuietWindow() {
        long nowSec = Instant.now().getEpochSecond();
        String[] ads = {AD_ONE, AD_TWO, AD_THREE, AD_FOUR};
        for (int i = 0; i < ads.length; i++) {
            sendGroupMessage(1020L + i, 1020L + i, 60021L + i, "Ali", ads[i], nowSec - 600);
            ingest(2020L + i, null, ads[i], Instant.ofEpochSecond(nowSec - 580));
        }
        drainOutbox();

        List<String> sent = sentMessages();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1)).contains("tezkor").contains("3 marta");
    }

    @Test
    void sourceIsReportedAgainAfterTheQuietWindow() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1030L, 1030L, 60031L, "Ali", AD_ONE, nowSec - 600);
        sendGroupMessage(1031L, 1031L, 60032L, "Vali", AD_TWO, nowSec - 600);
        ingest(2030L, null, AD_ONE, Instant.ofEpochSecond(nowSec - 300));
        jdbcTemplate.update(
                "UPDATE source_leak_notices SET notified_at = notified_at - interval '25 hours'");
        ingest(2031L, null, AD_TWO, Instant.ofEpochSecond(nowSec - 290));
        drainOutbox();

        assertThat(sentMessages()).hasSize(2);
    }
}
