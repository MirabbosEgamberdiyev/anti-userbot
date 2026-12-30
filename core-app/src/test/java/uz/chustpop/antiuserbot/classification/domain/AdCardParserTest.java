package uz.chustpop.antiuserbot.classification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AdCardParserTest {

    @Test
    void parsesTezkorTaxibotWrappedOrderCard() {
        String card =
                """
                🚕 Yangi taxi so'rovi

                👤 Ali Valiyev
                🔗 @ali_passenger
                🆔 554433221 · profil
                📞 +998 90 123 45 67

                🧭 Yo'nalish: Pop → Toshkent
                📍 Manba: TOSHKENT POP CHUST OLMOS

                💬 Popdan Toshkentga bugun 2 ta odam bor, kobalt bo'lsa yaxshi

                🕒 2026-12-30 17:35

                🔗 Asl xabarga o'tish (https://t.me/Toshkent_Pop_Chust_Olmos/987654)
                """;

        AdCardParser.ParsedAdCard parsed = AdCardParser.parse(card);

        assertThat(parsed.cardDetected()).isTrue();
        assertThat(parsed.sourceBacklinkChat()).isEqualTo("Toshkent_Pop_Chust_Olmos");
        assertThat(parsed.sourceBacklinkMessageId()).isEqualTo(987654L);
        assertThat(parsed.extractedSenderTelegramId()).isEqualTo(554433221L);
        assertThat(parsed.extractedSenderUsername()).isEqualTo("ali_passenger");
        assertThat(parsed.extractedSourceTitle()).isEqualTo("TOSHKENT POP CHUST OLMOS");
        assertThat(parsed.extractedPhone()).isEqualTo("+998901234567");
        assertThat(parsed.extractedBodyText())
                .isEqualTo("Popdan Toshkentga bugun 2 ta odam bor, kobalt bo'lsa yaxshi");
    }

    @Test
    void parsesMaskedPhoneAndPrivateChannelBacklink() {
        String card =
                """
                🚕 Yangi taxi so'rovi
                🆔 99887766
                📞 —
                📍 Manba: Chust VIP
                💬 Chustdan Toshkentga 1 ta pochta bor #PB12345
                https://t.me/c/1903454669/445566
                """;

        AdCardParser.ParsedAdCard parsed = AdCardParser.parse(card);

        assertThat(parsed.cardDetected()).isTrue();
        assertThat(parsed.sourceBacklinkChat()).isEqualTo("c/1903454669");
        assertThat(parsed.sourceBacklinkMessageId()).isEqualTo(445566L);
        assertThat(parsed.extractedPhone()).isNull();
        assertThat(parsed.extractedCanaryCode()).isEqualTo("PB12345");
        assertThat(parsed.extractedBodyText()).contains("Chustdan Toshkentga 1 ta pochta bor");
    }

    @Test
    void parsesOrdinaryMessageWithoutFalsePositive() {
        String normal = "Popdan Toshkentga 2 ta odam bor +998911112233";

        AdCardParser.ParsedAdCard parsed = AdCardParser.parse(normal);

        assertThat(parsed.cardDetected()).isFalse();
        assertThat(parsed.sourceBacklinkMessageId()).isNull();
        assertThat(parsed.extractedPhone()).isEqualTo("+998911112233");
        assertThat(parsed.extractedBodyText()).isEqualTo(normal);
    }

    @Test
    void watchlistMatcherHandlesZeroWidthAndCyrillicHomoglyphs() {
        assertThat(
                        WatchlistTextMatcher.matches(
                                "BOT_USERNAME",
                                "tezkor_taxibot",
                                "Buyurtma uchun @t\u200Bezk\u200Cor_tаxibot ga yozing"))
                .isTrue();
        assertThat(
                        WatchlistTextMatcher.matches(
                                "BOT_USERNAME", "grouphelptaxsibot", "TEZ TOP: @GroupHelpTaxsiBot"))
                .isTrue();
        assertThat(
                        WatchlistTextMatcher.matches(
                                "TEXT_PHRASE",
                                "vip guruh",
                                "Yopiq vір guruhga qo'shiling, bepul zakaz"))
                .isTrue();
        assertThat(
                        WatchlistTextMatcher.matches(
                                "BOT_USERNAME", "tezkor_taxibot", "Oddiy haydovchi xabari"))
                .isFalse();
    }
}
