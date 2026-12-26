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

    @Test
    void whoPostedOutsideFirstIsNotAccusedForPostingAgain() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2050L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2050L, 2050L, 70051L, "Vali", AD_ONE, nowSec - 300);

        ingest(2051L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
        assertThat(alerts()).isZero();
    }

    @Test
    void earlierPostOfSomebodyElseDoesNotHideTheLeak() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2060L, 70069L, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2060L, 2060L, 70061L, "Vali", AD_ONE, nowSec - 300);

        ingest(2061L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 100));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void anEarlierCopyDoesNotMakeTheAdTheCopiersOwn() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2070L, 2070L, 70071L, "Vali", AD_ONE, nowSec - 600);
        ingest(2070L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 500));
        sendGroupMessage(2071L, 2071L, 70071L, "Vali", AD_ONE, nowSec - 300);

        ingest(2071L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 290));

        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT delay_seconds FROM leak_matches ORDER BY created_at",
                                Long.class))
                .containsExactly(100L, 10L);
    }

    @Test
    void whoRepostsAnOwnAdEveryDayIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2080L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 86_700));
        sendGroupMessage(2080L, 2080L, 70081L, "Vali", AD_ONE, nowSec - 82_800);

        ingest(2081L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 10));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void whoPostedInTheGroupADayAgoIsNotAccusedForPostingOutside() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2090L, 2090L, LEAKER, "Karim", AD_ONE, nowSec - 86_700);
        sendGroupMessage(2091L, 2091L, 70091L, "Vali", AD_ONE, nowSec - 82_800);

        ingest(2090L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 10));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void forwardOfSomebodyElsesAdIsNotAnOwnPost() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2095L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        jdbcTemplate.update("UPDATE external_messages SET forward_origin_user_id = 70095");
        sendGroupMessage(2095L, 2095L, 70095L, "Vali", AD_ONE, nowSec - 300);

        ingest(2096L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 100));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void repeatingSomebodysAdInTheGroupYesterdayDoesNotHideTodaysLeak() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2097L, 2097L, 70097L, "Vali", AD_ONE, nowSec - 86_800);
        sendGroupMessage(2098L, 2098L, LEAKER, "Leaker", AD_ONE, nowSec - 86_700);
        sendGroupMessage(2099L, 2099L, 70097L, "Vali", AD_ONE, nowSec - 20);

        ingest(2097L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 10));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void anOwnAdWithTheSamePhoneDoesNotExcuseCopyingAnotherAd() {
        long nowSec = Instant.now().getEpochSecond();
        String ad =
                "Assalomu alaykum ertaga ertalab soat sakkizda Chustdan Toshkentga ikki kishi bor"
                        + " yuklari yengil manzil Chilonzor ";
        ingest(
                2110L,
                LEAKER,
                "Odam bor 1 kishi Chustdan Toshkentga 99 000 11 22",
                Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2110L, 2110L, 70110L, "Vali", ad + "90 123 45 67", nowSec - 300);

        ingest(2111L, LEAKER, ad + "99 000 11 22", Instant.ofEpochSecond(nowSec - 295));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void whoRewordedTheirOwnAdIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String phone = " 90 123 45 67";
        ingest(
                2120L,
                LEAKER,
                "Chustdan Toshkentga 2 kishi bor" + phone,
                Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(
                2120L,
                2120L,
                70120L,
                "Vali",
                "Chustdan Toshkentga 2 kishi bor" + phone,
                nowSec - 300);

        ingest(
                2121L,
                LEAKER,
                "Salom ertalabga odam bor Chustdan Toshkentga" + phone,
                Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void whoEditsTheirOwnEarlierPostIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = " kishi Chustdan Toshkentga 90 123 45 67";
        ingest(2130L, LEAKER, "Odam bor 2" + ad, Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2130L, 2130L, 70130L, "Vali", "Odam bor 2" + ad, nowSec - 300);

        ingestEdited(2130L, LEAKER, "Odam bor 1" + ad, Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void whoForwardsTheirOwnPostIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2140L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2140L, 2140L, 70140L, "Vali", AD_ONE, nowSec - 300);

        ingestForward(2141L, LEAKER, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void forwardOfAnOwnPostProvesWhoWasFirst() {
        long nowSec = Instant.now().getEpochSecond();
        ingestForward(2150L, LEAKER, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2150L, 2150L, 70150L, "Vali", AD_ONE, nowSec - 300);

        ingest(2151L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void aCopyMadeTooLateToCountDoesNotHideTheNextOne() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2160L, 2160L, 70160L, "Vali", AD_ONE, nowSec - 92_000);
        ingest(2160L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 2_000));
        sendGroupMessage(2161L, 2161L, 70160L, "Vali", AD_ONE, nowSec - 100);

        ingest(2161L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 95));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void whoRepostsDailyIsNotAccusedWhenAnotherMemberAlsoRepeatsItDaily() {
        long nowSec = Instant.now().getEpochSecond();
        for (int day = 2; day >= 1; day--) {
            long shift = day * 86_400L;
            ingest(2170L + day, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - shift - 300));
            sendGroupMessage(
                    2170L + day, 2170L + day, 70170L, "Vali", AD_ONE, nowSec - shift + 3_600);
        }

        ingest(2170L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 10));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void whoPostedAShortAdWithoutAPhoneFirstIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga";
        // Posted by others as well, long before: such a text belongs to nobody.
        sendGroupMessage(2180L, 2180L, 70181L, "Ali", ad, nowSec - 40_000);
        sendGroupMessage(2181L, 2181L, LEAKER, "Karim", ad, nowSec - 120);
        sendGroupMessage(2182L, 2182L, 70182L, "Vali", ad, nowSec - 20);

        ingest(2180L, LEAKER, ad, Instant.ofEpochSecond(nowSec - 10));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void whoPostedAShortAdOutsideFirstIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga";
        ingest(2190L, LEAKER, ad, Instant.ofEpochSecond(nowSec - 120));
        sendGroupMessage(2190L, 2190L, 70190L, "Vali", ad, nowSec - 20);

        ingest(2191L, LEAKER, ad, Instant.ofEpochSecond(nowSec - 10));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void anOwnShortAdWithAnotherPhoneDoesNotExcuseCopyingSomebodysAd() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga";
        ingest(2200L, LEAKER, ad + " 99 000 11 22", Instant.ofEpochSecond(nowSec - 600));
        ingest(2201L, LEAKER, ad, Instant.ofEpochSecond(nowSec - 500));
        sendGroupMessage(2200L, 2200L, 70200L, "Vali", ad + " 90 123 45 67", nowSec - 300);

        ingest(2202L, LEAKER, ad + " 90 123 45 67", Instant.ofEpochSecond(nowSec - 295));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void puttingSomebodysPhoneIntoAnOldPostIsACopy() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga";
        ingest(2210L, LEAKER, ad + " 99 000 11 22", Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2210L, 2210L, 70210L, "Vali", ad + " 90 123 45 67", nowSec - 300);

        ingestEdited(2210L, LEAKER, ad + " 90 123 45 67", Instant.ofEpochSecond(nowSec - 295));

        assertThat(alerts()).isEqualTo(1);
    }

    @Test
    void whoCorrectsThePhoneInTheirOwnPostIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga 90 123 45 6";
        ingest(2220L, LEAKER, ad + "7", Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2220L, 2220L, 70220L, "Vali", ad + "7", nowSec - 300);

        ingestEdited(2220L, LEAKER, ad + "8", Instant.ofEpochSecond(nowSec - 200));
        ingest(2221L, LEAKER, ad + "8", Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
    }

    @Test
    void swappingThePhoneInACopyIsNotASecondLeak() {
        long nowSec = Instant.now().getEpochSecond();
        String ad =
                "Assalomu alaykum ertaga ertalab soat sakkizda Chustdan Toshkentga ikki kishi bor"
                        + " yuklari yengil manzil Chilonzor ";
        sendGroupMessage(2230L, 2230L, 70230L, "Vali", ad + "90 123 45 67", nowSec - 600);
        ingest(2230L, LEAKER, ad + "90 123 45 67", Instant.ofEpochSecond(nowSec - 500));
        sendGroupMessage(2231L, 2231L, 70230L, "Vali", ad + "90 123 45 67", nowSec - 300);

        ingestEdited(2230L, LEAKER, ad + "99 000 11 22", Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isEqualTo(1);
    }

    @Test
    void rewordingACopyIsNotASecondLeak() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = " kishi Chustdan Toshkentga 90 123 45 67";
        sendGroupMessage(2240L, 2240L, 70240L, "Vali", "Odam bor 2" + ad, nowSec - 600);
        ingest(2240L, LEAKER, "Odam bor 2" + ad, Instant.ofEpochSecond(nowSec - 500));
        sendGroupMessage(2241L, 2241L, 70240L, "Vali", "Odam bor 2" + ad, nowSec - 300);

        ingestEdited(2240L, LEAKER, "Odam bor 1" + ad, Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isEqualTo(1);
    }

    @Test
    void replacingACopyWithTheAdOfAnotherMemberIsASecondLeak() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga ";
        sendGroupMessage(2250L, 2250L, 70250L, "Vali", ad + "90 123 45 67", nowSec - 600);
        ingest(2250L, LEAKER, ad + "90 123 45 67", Instant.ofEpochSecond(nowSec - 500));
        sendGroupMessage(2251L, 2251L, 70251L, "Ali", ad + "99 000 11 22", nowSec - 300);

        ingestEdited(2250L, LEAKER, ad + "99 000 11 22", Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isEqualTo(2);
    }

    @Test
    void whoClosedTheirOwnAdAndPostsItAgainIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String ad =
                "Assalomu alaykum Chustdan Toshkentga odam %s ertalab soat oltida yuradi manzil"
                        + " Chilonzor yuki kam 90 123 45 67";
        ingest(2260L, LEAKER, ad.formatted("bor"), Instant.ofEpochSecond(nowSec - 600));
        sendGroupMessage(2260L, 2260L, 70260L, "Vali", ad.formatted("bor"), nowSec - 300);
        ingestEdited(2260L, LEAKER, ad.formatted("ketdi"), Instant.ofEpochSecond(nowSec - 200));

        ingest(2261L, LEAKER, ad.formatted("bor"), Instant.ofEpochSecond(nowSec - 100));

        assertThat(leakMatches()).isZero();
    }

    private Integer leakMatches() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM leak_matches", Integer.class);
    }

    private Integer alerts() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM admin_alerts", Integer.class);
    }
}
