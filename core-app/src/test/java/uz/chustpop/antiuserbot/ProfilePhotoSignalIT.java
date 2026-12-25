package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** C2 may say "no profile photo" only after Telegram was asked and said so. */
class ProfilePhotoSignalIT extends TelegramFlowTestSupport {

    @Test
    void newcomerWithAPhotoIsNotAWeakProfile() {
        stubProfilePhotos(1);

        joinWithoutUsername(1500L, 65001L, Instant.now().getEpochSecond());

        assertThat(weakProfileEvidence(65001L)).isEmpty();
    }

    @Test
    void newcomerWithoutAPhotoIsAWeakProfile() {
        stubProfilePhotos(0);

        joinWithoutUsername(1510L, 65011L, Instant.now().getEpochSecond());

        assertThat(weakProfileEvidence(65011L))
                .singleElement()
                .asString()
                .contains("profil rasmi yo'q");
    }

    @Test
    void failedPhotoLookupIsNotReportedAsAMissingPhoto() {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getUserProfilePhotos"))
                        .willReturn(aResponse().withStatus(500)));

        joinWithoutUsername(1520L, 65021L, Instant.now().getEpochSecond());

        assertThat(status(65021L)).isEqualTo("MEMBER");
        assertThat(weakProfileEvidence(65021L)).isEmpty();
    }

    private List<String> weakProfileEvidence(long telegramUserId) {
        return jdbcTemplate.queryForList(
                "SELECT e.summary FROM evidence e JOIN members m ON m.id = e.member_id"
                        + " WHERE m.telegram_user_id = ? AND e.signal_code = 'C2'",
                String.class,
                telegramUserId);
    }
}
