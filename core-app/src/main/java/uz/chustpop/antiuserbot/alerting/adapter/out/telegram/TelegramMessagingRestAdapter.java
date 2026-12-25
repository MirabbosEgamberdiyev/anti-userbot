package uz.chustpop.antiuserbot.alerting.adapter.out.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient;
import uz.chustpop.antiuserbot.alerting.domain.TelegramTextLimits;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

@Component
public class TelegramMessagingRestAdapter implements TelegramMessagingClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramMessagingRestAdapter.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public TelegramMessagingRestAdapter(
            RestClient.Builder restClientBuilder,
            AntiUserbotProperties properties,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.restClient =
                TelegramBotApiClientFactory.create(
                        restClientBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @Override
    public TelegramSendResult sendMessage(SendMessageCommand command) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", command.chatId());
        body.put("text", TelegramTextLimits.truncate(command.text()));
        body.put("disable_web_page_preview", true);
        body.put("reply_markup", toReplyMarkup(command.inlineKeyboard()));
        if (command.replyToMessageId() != null) {
            body.put(
                    "reply_parameters",
                    Map.of(
                            "message_id",
                            command.replyToMessageId(),
                            "allow_sending_without_reply",
                            true));
        }
        return postTelegram("/sendMessage", body);
    }

    @Override
    public TelegramSendResult editMessageText(EditMessageCommand command) {
        Map<String, Object> body =
                Map.of(
                        "chat_id", command.chatId(),
                        "message_id", command.messageId(),
                        "text", TelegramTextLimits.truncate(command.text()),
                        "disable_web_page_preview", true,
                        "reply_markup", toReplyMarkup(command.inlineKeyboard()));
        return postTelegram("/editMessageText", body);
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

    @Override
    public boolean deleteMessage(long chatId, long messageId) {
        try {
            restClient
                    .post()
                    .uri("/deleteMessage")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("chat_id", chatId, "message_id", messageId))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception ex) {
            log.warn("Failed deleteMessage: {}", LogSanitizer.describe(ex));
            return false;
        }
    }

    private TelegramSendResult postTelegram(String path, Map<String, Object> body) {
        try {
            TelegramApiResponse response =
                    restClient
                            .post()
                            .uri(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .retrieve()
                            .body(TelegramApiResponse.class);
            if (response != null && response.ok() && response.result() != null) {
                return new TelegramSendResult.Sent(response.result().messageId());
            }
            return new TelegramSendResult.TransientFailure("Empty Telegram response");
        } catch (HttpClientErrorException ex) {
            int code = ex.getStatusCode().value();
            meterRegistry
                    .counter("telegram_api_errors_total", "code", String.valueOf(code))
                    .increment();
            if (code == 429) {
                int retryAfter = extractRetryAfter(ex.getResponseBodyAsString());
                return new TelegramSendResult.RateLimited(retryAfter);
            }
            String respBody = ex.getResponseBodyAsString();
            if (code == 400 && respBody.contains("message is not modified")) {
                return new TelegramSendResult.NotModified();
            }
            return new TelegramSendResult.PermanentFailure(code, respBody);
        } catch (HttpServerErrorException ex) {
            int code = ex.getStatusCode().value();
            meterRegistry
                    .counter("telegram_api_errors_total", "code", String.valueOf(code))
                    .increment();
            return new TelegramSendResult.TransientFailure("Telegram 5xx: " + code);
        } catch (Exception ex) {
            meterRegistry.counter("telegram_api_errors_total", "code", "network").increment();
            return new TelegramSendResult.TransientFailure(
                    "Network failure: " + LogSanitizer.describe(ex));
        }
    }

    private int extractRetryAfter(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode retryAfter = root.path("parameters").path("retry_after");
            if (retryAfter.isInt() && retryAfter.asInt() > 0) {
                return retryAfter.asInt();
            }
        } catch (Exception ignored) {
            // Fallback below when body isn't JSON
        }
        return 5;
    }

    private static Map<String, Object> toReplyMarkup(List<List<InlineButton>> rows) {
        if (rows == null || rows.isEmpty()) {
            return Map.of("inline_keyboard", List.of());
        }
        List<List<InlineButtonPayload>> mapped =
                rows.stream()
                        .map(
                                row ->
                                        row.stream()
                                                .map(
                                                        b ->
                                                                new InlineButtonPayload(
                                                                        b.text(),
                                                                        b.callbackData(),
                                                                        b.url()))
                                                .toList())
                        .toList();
        return Map.of("inline_keyboard", mapped);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record InlineButtonPayload(
            String text, @JsonProperty("callback_data") String callbackData, String url) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TelegramApiResponse(boolean ok, TelegramMsgResult result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TelegramMsgResult(@JsonProperty("message_id") long messageId) {}
}
