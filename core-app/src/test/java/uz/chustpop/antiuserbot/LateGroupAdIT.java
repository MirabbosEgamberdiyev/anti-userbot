package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.externalsource.application.usecase.LateGroupAdService;

/** After an outage the external copy can be processed before the group ad it was copied from. */
class LateGroupAdIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 71002L;

    @Autowired private LateGroupAdService lateGroupAds;

    @Test
    void copiesMadeInTheSameSecondDoNotHideEachOther() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2190L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        ingest(2191L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2190L, 2190L, 71091L, "Ali", AD_ONE, nowSec - 600);

        matchLateAds();

        assertThat(leakMatches()).isEqualTo(2);
        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void copyEditedAwayBeforeItsOriginalIsProcessedIsStillReported() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2195L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 597));
        ingestEdited(2195L, LEAKER, "Ketdi", Instant.ofEpochSecond(nowSec - 300));
        sendGroupMessage(2195L, 2195L, 71095L, "Ali", AD_ONE, nowSec - 600);

        matchLateAds();

        assertThat(leakMatches()).isEqualTo(1);
        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void copyClosedWithOneWordBeforeItsOriginalIsProcessedIsStillReported() {
        long nowSec = Instant.now().getEpochSecond();
        String ad =
                "Assalomu alaykum Chustdan Toshkentga odam %s ertalab soat oltida yuradi manzil"
                        + " Chilonzor yuki kam 90 123 45 67";
        ingest(2196L, LEAKER, ad.formatted("bor"), Instant.ofEpochSecond(nowSec - 597));
        ingestEdited(2196L, LEAKER, ad.formatted("ketdi"), Instant.ofEpochSecond(nowSec - 300));
        sendGroupMessage(2196L, 2196L, 71096L, "Ali", ad.formatted("bor"), nowSec - 600);

        matchLateAds();

        assertThat(leakMatches()).isEqualTo(1);
    }

    @Test
    void copyProcessedBeforeItsOriginalIsStillReported() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2100L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 597));
        sendGroupMessage(2100L, 2100L, 71001L, "Ali", AD_ONE, nowSec - 600);

        matchLateAds();
        matchLateAds();

        assertThat(leakMatches()).isEqualTo(1);
        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void postOlderThanTheLateAdIsNotItsCopy() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2110L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 700));
        sendGroupMessage(2110L, 2110L, 71011L, "Ali", AD_ONE, nowSec - 600);

        matchLateAds();

        assertThat(leakMatches()).isZero();
    }

    @Test
    void copyIsNotLostWhileTelegramCannotAnswer() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2120L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 597));
        sendGroupMessage(2120L, 2120L, 71021L, "Ali", AD_ONE, nowSec - 600);
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .willReturn(aResponse().withStatus(500)));
        matchLateAds();
        assertThat(leakMatches()).isZero();

        stubMemberStatus("member");
        matchLateAds();

        assertThat(alerts()).isEqualTo(1);
    }

    /** Ads are compared once they are old enough for a concurrent ingest to have finished. */
    private void matchLateAds() {
        jdbcTemplate.update("UPDATE ad_fingerprints SET created_at = now() - interval '1 minute'");
        lateGroupAds.matchPendingAds();
    }

    private Integer leakMatches() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM leak_matches", Integer.class);
    }

    private Integer alerts() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM admin_alerts", Integer.class);
    }
}
