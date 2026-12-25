package uz.chustpop.antiuserbot.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ExternalMessagePayload;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;
import uz.chustpop.antiuserbot.worker.service.PassiveExternalMessageRelay;

class PassiveExternalMessageRelayTest {

    private static final String MESSAGES = "/internal/v1/external-messages";

    @TempDir Path sessionDir;

    private WireMockServer wireMock;
    private MonitorWorkerProperties props;
    private CoreAppHttpClient client;
    private PassiveExternalMessageRelay relay;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
        props =
                new MonitorWorkerProperties(
                        "worker-1",
                        wireMock.baseUrl(),
                        "secret-123",
                        new MonitorWorkerProperties.TdlibProperties(
                                false, 0, "", "", sessionDir.toString(), 60000L, 30000L));
        var rf =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .version(HttpClient.Version.HTTP_1_1)
                                .connectTimeout(Duration.ofSeconds(3))
                                .build());
        client = new CoreAppHttpClient(RestClient.builder().requestFactory(rf), props);
        meterRegistry = new SimpleMeterRegistry();
        relay = new PassiveExternalMessageRelay(client, props, meterRegistry);
        wireMock.stubFor(
                get(urlPathEqualTo("/internal/v1/external-sources/active"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "[{\"id\":\"1\",\"telegramChatId\":-100777,\"username\":\"tracked\",\"title\":\"Tracked\",\"sourceType\":\"GROUP\",\"status\":\"ACTIVE\"}]")));
        relay.refreshActiveSources();
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    private static ExternalMessagePayload message(long chatId, long messageId) {
        return new ExternalMessagePayload(
                chatId,
                messageId,
                10L,
                "u",
                "https://t.me/tracked/" + messageId,
                "Odam bor Chustdan Toshkentga",
                Instant.parse("2026-12-15T10:00:00Z"));
    }

    private void stubIngest(int status) {
        wireMock.stubFor(
                post(urlPathEqualTo(MESSAGES))
                        .willReturn(
                                aResponse()
                                        .withStatus(status)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"accepted\":true,\"duplicate\":false,\"matchesFound\":0}")));
    }

    /** Dashboards and alerts.yml query these right after a deployment, before any message. */
    @Test
    void relayCountersAreExportedAtZeroBeforeTheFirstMessage() {
        for (String name :
                new String[] {
                    "worker_messages_forwarded_total",
                    "worker_messages_rejected_total",
                    "worker_messages_dropped_total"
                }) {
            assertThat(meterRegistry.find(name).counter()).as(name).isNotNull();
            assertThat(meterRegistry.find(name).counter().count()).as(name).isZero();
        }
        assertThat(meterRegistry.find("worker_relay_queue_size").gauge()).isNotNull();
    }

    @Test
    void incomingMessageIsOnlyQueuedOnTheTdlibThreadAndForwardedByTheDrain() {
        stubIngest(200);

        relay.onIncomingExternalMessage(message(-100777L, 1L));

        // No HTTP on the caller's (TDLib) thread.
        wireMock.verify(0, postRequestedFor(urlPathEqualTo(MESSAGES)));
        assertThat(relay.queuedMessages()).isEqualTo(1);

        relay.drainQueue();
        wireMock.verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)));
        assertThat(relay.queuedMessages()).isZero();
        assertThat(meterRegistry.counter("worker_messages_forwarded_total").count()).isEqualTo(1.0);
    }

    @Test
    void untrackedChatsAreIgnored() {
        relay.onIncomingExternalMessage(message(-100999L, 1L));
        assertThat(relay.queuedMessages()).isZero();
    }

    @Test
    void queueIsBoundedAndOverflowIsCountedAsDropped() {
        for (int i = 0; i < 10_005; i++) {
            relay.onIncomingExternalMessage(message(-100777L, i));
        }
        assertThat(relay.queuedMessages()).isEqualTo(10_000);
        assertThat(meterRegistry.counter("worker_messages_dropped_total").count()).isEqualTo(5.0);
    }

    @Test
    void outageKeepsMessagesInOrderAndRecoveryDeliversThemInOrder() {
        stubIngest(503);
        for (long i = 1; i <= 3; i++) {
            relay.onIncomingExternalMessage(message(-100777L, i));
        }
        relay.drainQueue();
        assertThat(relay.queuedMessages()).isEqualTo(3);

        wireMock.resetRequests();
        stubIngest(200);
        relay.drainQueue();

        List<LoggedRequest> sent = wireMock.findAll(postRequestedFor(urlPathEqualTo(MESSAGES)));
        assertThat(sent).hasSize(3);
        for (int i = 0; i < 3; i++) {
            assertThat(sent.get(i).getBodyAsString()).contains("\"messageId\":" + (i + 1));
        }
        assertThat(relay.queuedMessages()).isZero();
    }

    @Test
    void messageRejectedAsInvalidIsDroppedAndDoesNotBlockTheQueue() {
        wireMock.stubFor(
                post(urlPathEqualTo(MESSAGES))
                        .withRequestBody(equalToJson("{\"messageId\":1}", true, true))
                        .willReturn(aResponse().withStatus(400)));
        wireMock.stubFor(
                post(urlPathEqualTo(MESSAGES))
                        .withRequestBody(equalToJson("{\"messageId\":2}", true, true))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"accepted\":true,\"duplicate\":false,\"matchesFound\":0}")));
        relay.onIncomingExternalMessage(message(-100777L, 1L));
        relay.onIncomingExternalMessage(message(-100777L, 2L));

        relay.drainQueue();

        assertThat(relay.queuedMessages()).isZero();
        assertThat(meterRegistry.counter("worker_messages_rejected_total").count()).isEqualTo(1.0);
        assertThat(meterRegistry.counter("worker_messages_forwarded_total").count()).isEqualTo(1.0);
    }

    @Test
    void wrongInternalSecretKeepsMessagesQueued() {
        stubIngest(401);
        relay.onIncomingExternalMessage(message(-100777L, 1L));
        relay.drainQueue();
        assertThat(relay.queuedMessages()).isEqualTo(1);
    }

    @Test
    void undeliveredMessagesSurviveARestartViaTheSpoolFile() throws Exception {
        stubIngest(503);
        relay.onIncomingExternalMessage(message(-100777L, 7L));
        relay.onIncomingExternalMessage(message(-100777L, 8L));
        relay.drainQueue();

        relay.persistQueue();
        Path spool = sessionDir.resolve("relay-spool.jsonl");
        assertThat(spool).exists();
        assertThat(Files.readAllLines(spool)).hasSize(2);

        PassiveExternalMessageRelay restarted =
                new PassiveExternalMessageRelay(client, props, new SimpleMeterRegistry());
        assertThat(restarted.queuedMessages()).isEqualTo(2);
        assertThat(spool).doesNotExist();

        wireMock.resetRequests();
        stubIngest(200);
        restarted.drainQueue();
        List<LoggedRequest> sent = wireMock.findAll(postRequestedFor(urlPathEqualTo(MESSAGES)));
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).getBodyAsString())
                .contains("\"messageId\":7")
                // Same instant after the spool round trip (ISO or epoch, depending on the mapper).
                .containsAnyOf(
                        "\"publishedAt\":\"2026-12-15T10:00:00Z\"", "\"publishedAt\":1797328800.0");
    }

    @Test
    void sourcesAreKnownAfterARestartWhileCoreAppIsDown() {
        wireMock.stubFor(
                get(urlPathEqualTo("/internal/v1/external-sources/active"))
                        .willReturn(aResponse().withStatus(503)));
        PassiveExternalMessageRelay restarted =
                new PassiveExternalMessageRelay(client, props, new SimpleMeterRegistry());
        List<Long> toOpen = new ArrayList<>();
        restarted.registerSourcesUpdatedListener(
                sources -> sources.forEach(s -> toOpen.add(s.telegramChatId())));
        restarted.refreshActiveSources();

        restarted.onIncomingExternalMessage(message(-100777L, 9L));

        assertThat(restarted.queuedMessages()).isEqualTo(1);
        assertThat(restarted.findTrackedSource(-100777L).username()).isEqualTo("tracked");
        assertThat(toOpen).containsExactly(-100777L);
    }
}
