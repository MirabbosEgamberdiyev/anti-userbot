package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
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
    private static final String SET_COMMANDS = "/bottoken/setMyCommands";
    private static final String SET_SHORT_DESC = "/bottoken/setMyShortDescription";
    private static final String SET_DESC = "/bottoken/setMyDescription";

    private final WireMockServer telegram = new WireMockServer(wireMockConfig().dynamicPort());
    private AntiUserbotProperties.TelegramProperties settings;
    private TelegramBotLifecycleRunner runner;

    @BeforeEach
    void start() {
        telegram.start();
        settings = mock(AntiUserbotProperties.TelegramProperties.class);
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

        telegram.verify(
                3,
                postRequestedFor(urlPathEqualTo(SET_WEBHOOK))
                        .withRequestBody(containing("channel_post"))
                        .withRequestBody(containing("edited_channel_post")));
    }

    @Test
    void startupConfiguresBotCommandsAndProfileDescriptionsWithinTelegramLimits() {
        assertThat(TelegramBotLifecycleRunner.SHORT_DESCRIPTION.length()).isLessThanOrEqualTo(120);
        assertThat(TelegramBotLifecycleRunner.FULL_DESCRIPTION.length()).isLessThanOrEqualTo(512);
        assertThat(TelegramBotLifecycleRunner.SHORT_DESCRIPTION)
                .doesNotContainIgnoringCase("userbot");
        assertThat(TelegramBotLifecycleRunner.FULL_DESCRIPTION)
                .doesNotContainIgnoringCase("userbot");

        when(settings.registerBotCommands()).thenReturn(true);
        when(settings.adminChatId()).thenReturn(-100999L);
        telegram.stubFor(post(urlPathEqualTo(SET_WEBHOOK)).willReturn(aResponse().withStatus(200)));
        telegram.stubFor(
                post(urlPathEqualTo(SET_COMMANDS)).willReturn(aResponse().withStatus(200)));
        telegram.stubFor(
                post(urlPathEqualTo(SET_SHORT_DESC)).willReturn(aResponse().withStatus(200)));
        telegram.stubFor(post(urlPathEqualTo(SET_DESC)).willReturn(aResponse().withStatus(200)));

        runner.onApplicationReady();

        telegram.verify(4, postRequestedFor(urlPathEqualTo(SET_COMMANDS)));
        telegram.verify(
                1,
                postRequestedFor(urlPathEqualTo(SET_COMMANDS))
                        .withRequestBody(containing("\"type\":\"default\"")));
        telegram.verify(
                1,
                postRequestedFor(urlPathEqualTo(SET_COMMANDS))
                        .withRequestBody(containing("\"type\":\"all_group_chats\"")));
        telegram.verify(
                1,
                postRequestedFor(urlPathEqualTo(SET_SHORT_DESC))
                        .withRequestBody(containing("short_description")));
        telegram.verify(
                1,
                postRequestedFor(urlPathEqualTo(SET_DESC))
                        .withRequestBody(containing("PosbonOnlineBot")));
    }

    private void answer(int status) {
        telegram.stubFor(
                post(urlPathEqualTo(SET_WEBHOOK)).willReturn(aResponse().withStatus(status)));
    }
}
