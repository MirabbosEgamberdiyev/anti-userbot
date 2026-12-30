package uz.chustpop.antiuserbot.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.admin.application.usecase.AnalyticsAndReportsService;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;
import uz.chustpop.antiuserbot.shared.domain.TdlibConnectionState;
import uz.chustpop.antiuserbot.shared.domain.UzbekCyrillicTransliterator;

class EnterprisePhase3To5UnitTest {

    @Test
    void everyCatalogKeyHasNonBlankTranslationsInAllThreeLanguages() {
        assertThat(BotTextCatalog.allKeys()).isNotEmpty();
        for (String key : BotTextCatalog.allKeys()) {
            for (BotLanguage lang : BotLanguage.values()) {
                String value = BotTextCatalog.t(key, lang);
                assertThat(value).as("key=%s lang=%s", key, lang).isNotBlank().isNotEqualTo(key);
            }
        }
    }

    @Test
    void uzbekCyrillicTransliteratorPreservesHandlesCommandsUrlsAndAcronyms() {
        String input =
                "PosbonOnlineBot: @MirabbosEgamberdiyev /web_login https://t.me/PosbonOnlineBot"
                        + " ID OTP 2FA O'zbekiston G'alaba Shoshilinch Chust";
        String out = UzbekCyrillicTransliterator.toCyrillic(input);

        assertThat(out).contains("PosbonOnlineBot");
        assertThat(out).contains("@MirabbosEgamberdiyev");
        assertThat(out).contains("/web_login");
        assertThat(out).contains("https://t.me/PosbonOnlineBot");
        assertThat(out).contains("ID");
        assertThat(out).contains("OTP");
        assertThat(out).contains("2FA");
        assertThat(out).contains("Ўзбекистон");
        assertThat(out).contains("Ғалаба");
        assertThat(out).contains("Шошилинч");
        assertThat(out).contains("Чуст");
    }

    @Test
    void botTextCatalogLocalizesMenusAndFaqIntoRussianAndCyrillic() {
        String ruFaq =
                BotTextCatalog.localizeText(
                        BotTextCatalog.t("public.faq", BotLanguage.UZL), BotLanguage.RU);
        assertThat(ruFaq).contains("Часто задаваемые вопросы");
        assertThat(ruFaq).contains("никогда не блокирует автоматически");

        String ruBtn = BotTextCatalog.localizeButton("🚨 Shubhali a'zolar", BotLanguage.RU);
        assertThat(ruBtn).isEqualTo("🚨 Подозрительные");

        String uzcBtn = BotTextCatalog.localizeButton("🌐 Web boshqaruv paneli", BotLanguage.UZC);
        assertThat(uzcBtn).contains("Web").contains("бошқарув");
    }

    @Test
    void tdlibConnectionStateResolvesAllSevenCanonicalStates() {
        assertThat(TdlibConnectionState.resolve(false, false, false, null, null))
                .isEqualTo(TdlibConnectionState.DISABLED);
        assertThat(TdlibConnectionState.resolve(true, false, false, null, null))
                .isEqualTo(TdlibConnectionState.CONNECTING);
        assertThat(TdlibConnectionState.resolve(true, true, false, "STARTING", null))
                .isEqualTo(TdlibConnectionState.CONNECTING);
        assertThat(TdlibConnectionState.resolve(true, true, false, "AUTH_REQUIRED", "WAIT_CODE"))
                .isEqualTo(TdlibConnectionState.AWAITING_OTP);
        assertThat(
                        TdlibConnectionState.resolve(
                                true, true, false, "AUTH_REQUIRED", "WAIT_PASSWORD"))
                .isEqualTo(TdlibConnectionState.AWAITING_2FA);
        assertThat(TdlibConnectionState.resolve(true, true, true, "UP", "READY"))
                .isEqualTo(TdlibConnectionState.CONNECTED);
        assertThat(TdlibConnectionState.resolve(true, true, false, "DEGRADED", null))
                .isEqualTo(TdlibConnectionState.ERROR);
        assertThat(TdlibConnectionState.resolve(true, true, false, "DOWN", null))
                .isEqualTo(TdlibConnectionState.DISCONNECTED);

        for (TdlibConnectionState st : TdlibConnectionState.values()) {
            for (BotLanguage lang : BotLanguage.values()) {
                assertThat(BotTextCatalog.tdlibLabel(st, lang)).isNotBlank();
            }
        }
    }

    @Test
    void csvFormulaInjectionEscaperNeutralizesAllDangerousPrefixesAndControlChars() {
        assertThat(AnalyticsAndReportsService.escapeCsvCell("=CMD|' /C calc'!A0"))
                .startsWith("'=CMD");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("+SUM(A1:A2)")).startsWith("'+SUM");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("-10+20")).startsWith("'-10+20");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("@HYPERLINK(\"http://x\")"))
                .startsWith("\"'@HYPERLINK");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("  =1+1")).startsWith("'  =1+1");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("\t=1+1")).startsWith("'");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("Ali, \"Driver\"\nLine2"))
                .isEqualTo("\"Ali, \"\"Driver\"\" Line2\"");
        assertThat(AnalyticsAndReportsService.escapeCsvCell("Normal Name"))
                .isEqualTo("Normal Name");
    }

    @Test
    void botLanguageNormalizationDefaultsSafelyToUzbekLatin() {
        assertThat(BotLanguage.fromCode("uzl")).isEqualTo(BotLanguage.UZL);
        assertThat(BotLanguage.fromCode("UZC")).isEqualTo(BotLanguage.UZC);
        assertThat(BotLanguage.fromCode("ru")).isEqualTo(BotLanguage.RU);
        assertThat(BotLanguage.fromCode("fr")).isEqualTo(BotLanguage.UZL);
        assertThat(BotLanguage.fromCode(null)).isEqualTo(BotLanguage.UZL);
    }
}
