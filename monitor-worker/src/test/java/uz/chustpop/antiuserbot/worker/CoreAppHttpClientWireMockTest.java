package uz.chustpop.antiuserbot.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ExternalMessagePayload;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;
import uz.chustpop.antiuserbot.worker.service.PassiveExternalMessageRelay;

class CoreAppHttpClientWireMockTest {

    private WireMockServer wireMock;
    private PassiveExternalMessageRelay relay;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
        var props =
                new MonitorWorkerProperties(
                        "worker-1",
                        wireMock.baseUrl(),
                        "secret-123",
                        new MonitorWorkerProperties.TdlibProperties(
                                false, 0, "", "", "./tdlib-test", 60000L, 30000L));
        var requestFactory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .version(HttpClient.Version.HTTP_1_1)
                                .connectTimeout(Duration.ofSeconds(3))
                                .build());
        var client =
                new CoreAppHttpClient(RestClient.builder().requestFactory(requestFactory), props);
        relay = new PassiveExternalMessageRelay(client, props, new SimpleMeterRegistry());
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void refreshesSourcesBuffersOnTransientFailureAndDrainsOnRecovery() {
        wireMock.stubFor(
                get(urlPathEqualTo("/internal/v1/external-sources/active"))
                        .withHeader("X-Internal-Secret", equalTo("secret-123"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "[{\"id\":\"1\",\"telegramChatId\":-100999,\"username\":\"raqobat\",\"title\":\"Raqobat\",\"sourceType\":\"GROUP\",\"status\":\"ACTIVE\"}]")));

        assertThat(relay.currentTdlibStatus()).isEqualTo("DEGRADED");
        relay.updateTdlibStatus("UP");
        relay.refreshActiveSources();
        assertThat(relay.trackedChatIds()).containsExactly(-100999L);

        wireMock.stubFor(
                post(urlPathEqualTo("/internal/v1/external-messages"))
                        .willReturn(aResponse().withStatus(503)));

        relay.onIncomingExternalMessage(
                new ExternalMessagePayload(
                        -100999L,
                        42L,
                        2002L,
                        "leaker",
                        "https://t.me/raqobat/42",
                        "Odam bor Chustdan Toshkentga +998901112233",
                        Instant.parse("2026-12-15T10:00:00Z")));
        // core-app is down: the drain keeps the message queued instead of losing it.
        relay.drainQueue();
        assertThat(relay.queuedMessages()).isEqualTo(1);

        wireMock.stubFor(
                post(urlPathEqualTo("/internal/v1/external-messages"))
                        .withHeader("X-Internal-Secret", equalTo("secret-123"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"accepted\":true,\"duplicate\":false,\"matchesFound\":1}")));

        wireMock.stubFor(
                post(urlPathEqualTo("/internal/v1/monitor-worker/heartbeat"))
                        .willReturn(aResponse().withStatus(200)));

        relay.registerUnopenedSources(() -> Set.of(-100555L));
        relay.sendHeartbeatAndDrainRetries();
        assertThat(relay.queuedMessages()).isZero();
        wireMock.verify(2, postRequestedFor(urlPathEqualTo("/internal/v1/external-messages")));
        wireMock.verify(
                1,
                postRequestedFor(urlPathEqualTo("/internal/v1/monitor-worker/heartbeat"))
                        .withRequestBody(
                                matchingJsonPath("$.unopenedSourceChatIds[?(@ == -100555)]")));
    }
}
