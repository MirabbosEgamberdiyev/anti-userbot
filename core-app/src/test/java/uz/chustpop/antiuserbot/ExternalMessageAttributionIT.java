package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Who copied an ad, and whether it was a copy at all, must not depend on accidents. */
class ExternalMessageAttributionIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 70002L;

    @Test
    void leakIsNotBlamedOnAnOutsiderWhileTelegramCannotAnswer() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2000L, 2000L, 70001L, "Ali", AD_ONE, nowSec - 600);
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .willReturn(aResponse().withStatus(500)));
        Instant copiedAt = Instant.ofEpochSecond(nowSec - 300);

        // Refused, so the worker keeps the message and sends it again.
        assertThat(ingest(2001L, LEAKER, AD_ONE, copiedAt).getStatusCode().is5xxServerError())
                .isTrue();

        stubMemberStatus("member");
        assertThat(ingest(2001L, LEAKER, AD_ONE, copiedAt).getStatusCode().is2xxSuccessful())
                .isTrue();
        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void editingAnOwnOlderPostIsNotACopy() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2010L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 100));
        sendGroupMessage(2010L, 2010L, 70011L, "Ali", AD_ONE, nowSec - 40);

        ingestEdited(2010L, LEAKER, AD_ONE + " !!!", Instant.ofEpochSecond(nowSec - 35));

        assertThat(alerts()).isZero();
    }

    @Test
    void replacingAnOldPostWithACopiedAdIsACopy() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2020L, LEAKER, "Assalomu alaykum hammaga", Instant.ofEpochSecond(nowSec - 100));
        sendGroupMessage(2020L, 2020L, 70021L, "Ali", AD_ONE, nowSec - 40);

        ingestEdited(2020L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 35));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void repostingAnOwnAdThatSomebodyElseRepeatedIsNotALeak() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2030L, 2030L, LEAKER, "Karim", AD_ONE, nowSec - 100);
        sendGroupMessage(2031L, 2031L, 70031L, "Vali", AD_ONE, nowSec - 40);

        ingest(2030L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 35));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void repeatingSomebodysAdInTheGroupFirstDoesNotHideTheLeak() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2040L, 2040L, 70041L, "Ali", AD_ONE, nowSec - 100);
        sendGroupMessage(2041L, 2041L, LEAKER, "Leaker", AD_ONE, nowSec - 60);

        ingest(2040L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 35));

        assertThat(alerts()).isEqualTo(1);
    }

    private Integer leakMatches() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM leak_matches", Integer.class);
    }

    private Integer alerts() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM admin_alerts", Integer.class);
    }
}
