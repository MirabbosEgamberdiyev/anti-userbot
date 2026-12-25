package uz.chustpop.antiuserbot.moderation.adapter.out.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient.ModerationGatewayException;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

@Component
public class TelegramModerationRestAdapter implements TelegramModerationClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramModerationRestAdapter.class);

    private final RestClient restClient;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;

    public TelegramModerationRestAdapter(
            RestClient.Builder restClientBuilder,
            AntiUserbotProperties properties,
            MeterRegistry meterRegistry,
            ObjectMapper objectMapper) {
        this.restClient =
                TelegramBotApiClientFactory.create(
                        restClientBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
        this.meterRegistry = meterRegistry;
        this.objectMapper = objectMapper;
    }

    @Override
    public void banChatMember(long chatId, long telegramUserId) {
        postModeration("/banChatMember", Map.of("chat_id", chatId, "user_id", telegramUserId));
    }

    @Override
    public void unbanChatMember(long chatId, long telegramUserId) {
        postModeration(
                "/unbanChatMember",
                Map.of("chat_id", chatId, "user_id", telegramUserId, "only_if_banned", true));
    }

    @Override
    public void answerCallbackQuery(String callbackQueryId, String text, boolean showAlert) {
        try {
            restClient
                    .post()
                    .uri("/answerCallbackQuery")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(
                            Map.of(
                                    "callback_query_id", callbackQueryId,
                                    "text", text != null ? text : "",
                                    "show_alert", showAlert))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Failed answerCallbackQuery: {}", LogSanitizer.describe(ex));
        }
    }

    private void postModeration(String path, Map<String, Object> body) {
        try {
            restClient
                    .post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            meterRegistry
                    .counter("telegram_api_errors_total", "code", String.valueOf(code))
                    .increment();
            String description = telegramDescription(ex.getResponseBodyAsString());
            log.warn("Telegram {} failed status={} description={}", path, code, description);
            throw new ModerationGatewayException(
                    "Telegram " + code + (description.isEmpty() ? "" : ": " + description),
                    ex.getStatusCode().is5xxServerError());
        } catch (RestClientException ex) {
            meterRegistry.counter("telegram_api_errors_total", "code", "network").increment();
            log.warn("Telegram {} network failure: {}", path, LogSanitizer.describe(ex));
            throw new ModerationGatewayException("Telegram bilan aloqa yo'q", true);
        }
    }

    private String telegramDescription(String body) {
        try {
            String description = objectMapper.readTree(body).path("description").asText("");
            return LogSanitizer.sanitize(
                    description.length() > 150 ? description.substring(0, 150) : description);
        } catch (Exception ex) {
            return "";
        }
    }
}
