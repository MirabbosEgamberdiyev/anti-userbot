package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A short everyday ad without a phone number does not identify who wrote it. */
class GenericAdMatchIT extends TelegramFlowTestSupport {

    private static final String GENERIC_AD = "Odam bor 1 kishi Chustdan Toshkentga";

    @Test
    void sameDepartureTimeDoesNotMakeTwoAdsShareAPhone() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Chustdan Toshkentga 1 kishi bor 20:00 +998 90 ";
        sendGroupMessage(2200L, 2200L, 72001L, "Ali", ad + "111 22 33", nowSec - 600);

        ingest(2200L, 72002L, ad + "777 88 99", Instant.ofEpochSecond(nowSec - 300));

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM leak_matches", Integer.class))
                .isZero();
    }

    @Test
    void twoPassengersPostingTheSameShortAdWithoutPhonesAreNotALeak() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(1100L, 1100L, 61001L, "Ali", GENERIC_AD, nowSec - 1200);
        joinMember(1101L, 61002L, "vali", nowSec - 3600);

        ingest(2100L, 61002L, GENERIC_AD, Instant.ofEpochSecond(nowSec - 600));

        assertThat(leaksBy(61002L)).isZero();
        assertThat(riskLevels(61002L)).doesNotContain("HIGH", "CRITICAL");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM admin_alerts", Integer.class))
                .isZero();
    }

    @Test
    void shortAdWhosePhoneIsOnlyInOneOfTheTwoMessagesIsNotALeakEither() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(
                1110L, 1110L, 61011L, "Ali", GENERIC_AD + " 90 111 22 33", nowSec - 1200);
        joinMember(1111L, 61012L, "vali", nowSec - 3600);

        ingest(2110L, 61012L, GENERIC_AD, Instant.ofEpochSecond(nowSec - 600));

        assertThat(leaksBy(61012L)).isZero();
    }

    @Test
    void shortAdCopiedWithItsPhoneNumberIsStillALeak() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = GENERIC_AD + " 90 111 22 33";
        sendGroupMessage(1120L, 1120L, 61021L, "Ali", ad, nowSec - 1200);
        joinMember(1121L, 61022L, "vali", nowSec - 3600);

        ingest(2120L, 61022L, ad, Instant.ofEpochSecond(nowSec - 600));

        assertThat(leaksBy(61022L)).isEqualTo(1);
        assertThat(riskLevels(61022L)).contains("HIGH");
    }

    private Integer leaksBy(long telegramUserId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM leak_matches WHERE external_author_id = ?",
                Integer.class,
                telegramUserId);
    }

    private List<String> riskLevels(long telegramUserId) {
        return jdbcTemplate.queryForList(
                "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id"
                        + " WHERE m.telegram_user_id = ?",
                String.class,
                telegramUserId);
    }
}
