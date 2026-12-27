package uz.chustpop.antiuserbot.alerting.adapter.out.telegram;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.EditMessageCommand;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.InlineButton;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.SendMessageCommand;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.TelegramSendResult;
import uz.chustpop.antiuserbot.moderation.adapter.out.telegram.TelegramModerationRestAdapter;
import uz.chustpop.antiuserbot.moderation.application.port.out.TelegramModerationClient;
import uz.chustpop.antiuserbot.monitoring.adapter.out.telegram.TelegramMembershipRestAdapter;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

class TelegramAdaptersWireMockTest {

    private WireMockServer wireMock;
    private TelegramMembershipRestAdapter membershipAdapter;
    private TelegramMessagingRestAdapter messagingAdapter;
    private TelegramModerationRestAdapter moderationAdapter;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();

        AntiUserbotProperties props =
                new AntiUserbotProperties(
                        new AntiUserbotProperties.TelegramProperties(
                                wireMock.baseUrl(),
                                "test-token",
                                "secret",
                                -1001L,
                                -1002L,
                                List.of(100001L),
                                List.of(100001L),
                                1000L,
                                "https://admin.local",
                                false,
                                null,
                                true,
                                ""),
                        new AntiUserbotProperties.SecurityProperties(
                                "internal",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXowMTIzNDU=",
                                null),
                        new AntiUserbotProperties.DetectionProperties(
                                0.85, 24, 30, 3, 5, 5, 72, 24, 7, 24, 10, 90, 365, 10L, 30),
                        null,
                        null);

        meterRegistry = new SimpleMeterRegistry();
        var requestFactory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .version(HttpClient.Version.HTTP_1_1)
                                .connectTimeout(Duration.ofSeconds(3))
                                .build());
        RestClient.Builder builder = RestClient.builder().requestFactory(requestFactory);
        membershipAdapter = new TelegramMembershipRestAdapter(builder, props, meterRegistry);
        messagingAdapter =
                new TelegramMessagingRestAdapter(builder, props, new ObjectMapper(), meterRegistry);
        moderationAdapter =
                new TelegramModerationRestAdapter(
                        builder, props, meterRegistry, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void getChatMemberHandlesActiveMemberAnd400UnseenUser() {
        wireMock.stubFor(
                get(urlPathEqualTo("/bottest-token/getChatMember"))
                        .withQueryParam(
                                "user_id",
                                com.github.tomakehurst.wiremock.client.WireMock.equalTo("123"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));

        wireMock.stubFor(
                get(urlPathEqualTo("/bottest-token/getChatMember"))
                        .withQueryParam(
                                "user_id",
                                com.github.tomakehurst.wiremock.client.WireMock.equalTo("999"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: user not found\"}")));

        assertThat(membershipAdapter.findMemberStatus(-1001L, 123L))
                .contains(MembershipStatus.MEMBER);
        assertThat(membershipAdapter.findMemberStatus(-1001L, 999L)).isEmpty();
        assertThat(meterRegistry.counter("telegram_api_errors_total", "code", "400").count())
                .isEqualTo(1.0);
    }

    @Test
    void messagingAdapterClassifies429NotModified403And5xx() {
        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/sendMessage"))
                        .willReturn(
                                aResponse()
                                        .withStatus(429)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":429,\"parameters\":{\"retry_after\":12}}")));

        var rlResult =
                messagingAdapter.sendMessage(
                        new SendMessageCommand(
                                -1002L,
                                "Alert",
                                List.of(List.of(InlineButton.callback("BAN", "tok")))));
        assertThat(rlResult).isEqualTo(new TelegramSendResult.RateLimited(12));

        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/editMessageText"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: message is not modified\"}")));
        assertThat(
                        messagingAdapter.editMessageText(
                                new EditMessageCommand(-1002L, 55L, "Same", List.of())))
                .isEqualTo(new TelegramSendResult.NotModified());

        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/sendMessage"))
                        .willReturn(aResponse().withStatus(403).withBody("{\"ok\":false}")));
        assertThat(messagingAdapter.sendMessage(new SendMessageCommand(-1002L, "Alert", List.of())))
                .isInstanceOf(TelegramSendResult.PermanentFailure.class);

        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/sendMessage"))
                        .willReturn(aResponse().withStatus(502)));
        assertThat(messagingAdapter.sendMessage(new SendMessageCommand(-1002L, "Alert", List.of())))
                .isInstanceOf(TelegramSendResult.TransientFailure.class);
    }

    @Test
    void moderationAdapterCallsBanAndPropagates403Error() {
        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/banChatMember"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":true}")));
        moderationAdapter.banChatMember(-1001L, 777L);

        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/banChatMember"))
                        .willReturn(
                                aResponse()
                                        .withStatus(403)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":403,\"description\":"
                                                        + "\"Forbidden: bot is not a member of the"
                                                        + " supergroup chat\"}")));
        // The gateway error carries Telegram's reason (shown to the admin), never the token/URL.
        assertThatThrownBy(() -> moderationAdapter.banChatMember(-1001L, 888L))
                .isInstanceOf(TelegramModerationClient.ModerationGatewayException.class)
                .hasMessageContaining("Telegram 403")
                .hasMessageContaining("bot is not a member")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("test-token"));
        assertThat(
                        meterRegistry
                                .get("telegram_api_errors_total")
                                .tag("code", "403")
                                .counter()
                                .count())
                .isGreaterThanOrEqualTo(1.0);
    }

    @Test
    void moderationAdapterMapsNetworkFailureToGatewayErrorWithoutLeakingUrl() {
        wireMock.stubFor(
                post(urlPathEqualTo("/bottest-token/unbanChatMember"))
                        .willReturn(
                                aResponse()
                                        .withFault(
                                                com.github.tomakehurst.wiremock.http.Fault
                                                        .CONNECTION_RESET_BY_PEER)));
        assertThatThrownBy(() -> moderationAdapter.unbanChatMember(-1001L, 888L))
                .isInstanceOf(TelegramModerationClient.ModerationGatewayException.class)
                .hasMessage("Telegram bilan aloqa yo'q");
    }
}
