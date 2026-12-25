package uz.chustpop.antiuserbot.monitoring.adapter.out.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import uz.chustpop.antiuserbot.monitoring.application.port.out.TelegramProfileClient;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/** Calls Telegram Bot API getUserProfilePhotos. */
@Component
public class TelegramProfileRestAdapter implements TelegramProfileClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramProfileRestAdapter.class);

    private final RestClient restClient;
    private final MeterRegistry meterRegistry;

    public TelegramProfileRestAdapter(
            RestClient.Builder restClientBuilder,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry) {
        this.restClient =
                TelegramBotApiClientFactory.create(
                        restClientBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
        this.meterRegistry = meterRegistry;
    }

    @Override
    public Optional<Boolean> hasProfilePhoto(long telegramUserId) {
        try {
            ProfilePhotosResponse response =
                    restClient
                            .get()
                            .uri(
                                    uriBuilder ->
                                            uriBuilder
                                                    .path("/getUserProfilePhotos")
                                                    .queryParam("user_id", telegramUserId)
                                                    .queryParam("limit", 1)
                                                    .build())
                            .retrieve()
                            .body(ProfilePhotosResponse.class);
            if (response == null || !response.ok() || response.result() == null) {
                return Optional.empty();
            }
            return Optional.of(response.result().totalCount() > 0);
        } catch (RestClientResponseException ex) {
            countError(String.valueOf(ex.getStatusCode().value()));
            log.warn("Telegram getUserProfilePhotos error status={}", ex.getStatusCode().value());
            return Optional.empty();
        } catch (Exception ex) {
            countError("network");
            log.warn("Telegram getUserProfilePhotos failure: {}", LogSanitizer.describe(ex));
            return Optional.empty();
        }
    }

    private void countError(String code) {
        meterRegistry.counter("telegram_api_errors_total", "code", code).increment();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProfilePhotosResponse(boolean ok, ProfilePhotos result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProfilePhotos(@JsonProperty("total_count") int totalCount) {}
}
