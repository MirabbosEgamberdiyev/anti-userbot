package uz.chustpop.antiuserbot.monitoring.adapter.out.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.monitoring.application.port.out.TelegramMembershipClient;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/** Calls Telegram Bot API getChatMember via thin RestClient adapter. */
@Component
public class TelegramMembershipRestAdapter implements TelegramMembershipClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramMembershipRestAdapter.class);

    private final RestClient restClient;
    private final MeterRegistry meterRegistry;

    public TelegramMembershipRestAdapter(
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
    public Optional<MembershipStatus> findMemberStatus(long chatId, long telegramUserId) {
        try {
            GetChatMemberResponse response =
                    restClient
                            .get()
                            .uri(
                                    uriBuilder ->
                                            uriBuilder
                                                    .path("/getChatMember")
                                                    .queryParam("chat_id", chatId)
                                                    .queryParam("user_id", telegramUserId)
                                                    .build())
                            .retrieve()
                            .body(GetChatMemberResponse.class);

            if (response == null || !response.ok() || response.result() == null) {
                return Optional.empty();
            }
            return Optional.of(MembershipStatus.fromTelegramStatus(response.result().status()));
        } catch (HttpClientErrorException ex) {
            HttpStatusCode status = ex.getStatusCode();
            meterRegistry
                    .counter("telegram_api_errors_total", "code", String.valueOf(status.value()))
                    .increment();
            if (status.value() == 400) {
                // ADR-005: getChatMember returns 400 user not found / PARTICIPANT_ID_INVALID
                // for unseen or non-member user IDs.
                log.debug("Telegram getChatMember returned 400 for chatId={}", chatId);
                return Optional.empty();
            }
            log.warn("Telegram getChatMember client error status={}", status.value());
            if (status.value() == 401 || status.value() == 429) {
                throw new MembershipUnavailableException("getChatMember " + status.value());
            }
            return Optional.empty();
        } catch (HttpServerErrorException ex) {
            meterRegistry
                    .counter(
                            "telegram_api_errors_total",
                            "code",
                            String.valueOf(ex.getStatusCode().value()))
                    .increment();
            log.warn("Telegram getChatMember server error status={}", ex.getStatusCode().value());
            throw new MembershipUnavailableException("getChatMember " + ex.getStatusCode().value());
        } catch (Exception ex) {
            meterRegistry.counter("telegram_api_errors_total", "code", "network").increment();
            log.warn("Telegram getChatMember network failure: {}", LogSanitizer.describe(ex));
            throw new MembershipUnavailableException("getChatMember: no answer");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GetChatMemberResponse(boolean ok, ChatMemberResult result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatMemberResult(String status) {}
}
