package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.externalsource.application.usecase.LateGroupAdService;

/** An ad exists since its text appeared, which for an edited message is later than its sending. */
class EditedGroupAdIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 73002L;

    @Autowired private LateGroupAdService lateGroupAds;

    @Test
    void copyOfATextAddedByAnEditIsMeasuredFromTheEdit() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2300L, 2300L, 73001L, "Ali", "Assalomu alaykum hammaga", nowSec - 700);
        editGroupMessage(2301L, 2300L, 73001L, AD_ONE, nowSec - 700, nowSec - 100);

        ingest(2300L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 95));

        assertThat(delays()).isEqualTo("5");
    }

    @Test
    void replacedAdIsMeasuredFromTheEditAndACosmeticEditIsNot() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2310L, 2310L, 73011L, "Ali", AD_TWO, nowSec - 700);
        editGroupMessage(2311L, 2310L, 73011L, AD_THREE, nowSec - 700, nowSec - 100);
        editGroupMessage(2312L, 2310L, 73011L, AD_THREE + " !!!", nowSec - 700, nowSec - 50);

        ingest(2310L, LEAKER, AD_THREE, Instant.ofEpochSecond(nowSec - 95));

        assertThat(delays()).isEqualTo("5");
    }

    @Test
    void copyOfTheTextBeforeTheEditIsFoundWhenEverythingArrivesLate() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2330L, 2330L, 73031L, "Ali", AD_TWO, nowSec - 900);
        editGroupMessage(2331L, 2330L, 73031L, AD_THREE, nowSec - 900, nowSec - 300);

        ingest(2330L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 895));

        assertThat(delays()).isEqualTo("5");
    }

    @Test
    void copyStoredBeforeAnAdThatWasEditedIsFoundByTheLateCheck() {
        long nowSec = Instant.now().getEpochSecond();
        ingest(2340L, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 895));
        sendGroupMessage(2340L, 2340L, 73041L, "Ali", AD_TWO, nowSec - 900);
        editGroupMessage(2341L, 2340L, 73041L, AD_THREE, nowSec - 900, nowSec - 300);
        jdbcTemplate.update("UPDATE ad_fingerprints SET created_at = now() - interval '1 minute'");
        lateGroupAds.matchPendingAds();

        assertThat(delays()).isEqualTo("5");
    }

    @Test
    void copyWithThePhoneFromBeforeTheEditIsFound() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Chustdan Toshkentga 2 kishi bor 90 123 45 6";
        sendGroupMessage(2350L, 2350L, 73051L, "Ali", ad + "7", nowSec - 900);
        editGroupMessage(2351L, 2350L, 73051L, ad + "8", nowSec - 900, nowSec - 600);

        ingest(2350L, LEAKER, ad + "7", Instant.ofEpochSecond(nowSec - 500));

        assertThat(delays()).isEqualTo("400");
    }

    @Test
    void ownerOfThePhoneAnEditPutIntoTheAdIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Chustdan Toshkentga ";
        sendGroupMessage(2360L, 2360L, 73061L, "Ali", ad + "90 123 45 67", nowSec - 900);
        ingest(2360L, LEAKER, ad + "99 000 11 22", Instant.ofEpochSecond(nowSec - 700));

        editGroupMessage(2361L, 2360L, 73061L, ad + "99 000 11 22", nowSec - 900, nowSec - 300);
        jdbcTemplate.update(
                "UPDATE ad_fingerprints SET created_at = created_at - interval '1 minute'");
        lateGroupAds.matchPendingAds();

        assertThat(delays()).isNull();
    }

    @Test
    void whoPostedOutsideBeforeTheEditIsNotAccused() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(2320L, 2320L, 73021L, "Vali", "Assalomu alaykum", nowSec - 705);
        ingest(2320L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 700));

        editGroupMessage(2321L, 2320L, 73021L, AD_ONE, nowSec - 705, nowSec - 100);
        jdbcTemplate.update("UPDATE ad_fingerprints SET created_at = now() - interval '1 minute'");
        lateGroupAds.matchPendingAds();

        assertThat(delays()).isNull();
    }

    private void editGroupMessage(
            long updateId, long msgId, long userId, String text, long dateSec, long editSec) {
        postWebhook(
                """
                {"update_id": %d, "edited_message": {"message_id": %d,
                  "from": {"id": %d, "is_bot": false, "first_name": "A", "username": "u%d"},
                  "chat": {"id": %d, "type": "supergroup"},
                  "date": %d, "edit_date": %d, "text": "%s"}}
                """
                        .formatted(
                                updateId,
                                msgId,
                                userId,
                                userId,
                                MONITORED_GROUP_ID,
                                dateSec,
                                editSec,
                                text));
    }

    private String delays() {
        return jdbcTemplate.queryForObject(
                "SELECT string_agg(delay_seconds::text, ',') FROM leak_matches", String.class);
    }
}
