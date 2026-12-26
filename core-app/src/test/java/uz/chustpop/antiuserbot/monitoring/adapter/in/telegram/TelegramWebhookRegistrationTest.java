package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

/** Without a registered webhook Telegram sends nothing, so a failure at startup must not last. */
class TelegramWebhookRegistrationTest {

    private static final String SET_WEBHOOK = "/bottoken/setWebhook";

    private final WireMockServer telegram = new WireMockServer(wireMockConfig().dynamicPort());
    private TelegramBotLifecycleRunner runner;

    @BeforeEach
    void start() {
        telegram.start();
        AntiUserbotProperties.TelegramProperties settings =
                mock(AntiUserbotProperties.TelegramProperties.class);
        when(settings.apiBaseUrl()).thenReturn(telegram.baseUrl());
        when(settings.botToken()).thenReturn("token");
        when(settings.webhookSecretToken()).thenReturn("secret");
        when(settings.webhookPublicUrl()).thenReturn("https://bot.example.uz/telegram/webhook");
        AntiUserbotProperties properties = mock(AntiUserbotProperties.class);
        when(properties.telegram()).thenReturn(settings);
        runner =
                new TelegramBotLifecycleRunner(
                        RestClient.builder().requestFactory(new SimpleClientHttpRequestFactory()),
                        properties);
    }

    @AfterEach
    void stop() {
        telegram.stop();
    }

    @Test
    void registrationThatFailedAtStartupIsRepeatedUntilItSucceeds() {
        answer(503);
        runner.onApplicationReady();
        runner.retryWebhookRegistration();
        telegram.verify(2, postRequestedFor(urlPathEqualTo(SET_WEBHOOK)));

        answer(200);
        runner.retryWebhookRegistration();
        runner.retryWebhookRegistration();

        telegram.verify(3, postRequestedFor(urlPathEqualTo(SET_WEBHOOK)));
    }

    private void answer(int status) {
        telegram.stubFor(
                post(urlPathEqualTo(SET_WEBHOOK)).willReturn(aResponse().withStatus(status)));
    }
}
