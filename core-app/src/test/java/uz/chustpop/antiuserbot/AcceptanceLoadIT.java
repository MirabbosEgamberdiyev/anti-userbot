package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import uz.chustpop.antiuserbot.externalsource.application.port.in.IngestExternalMessageUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.IngestExternalMessageUseCase.IngestExternalMessageCommand;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.TelegramActor;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.TelegramUpdateCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.UpdateKind;

@SpringBootTest
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AcceptanceLoadIT {

    private static final long MONITORED_GROUP_ID = -1001234567890L;
    private static final WireMockServer TELEGRAM_MOCK =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        TELEGRAM_MOCK.start();
    }

    @DynamicPropertySource
    static void registerWireMock(DynamicPropertyRegistry registry) {
        registry.add("anti-userbot.telegram.api-base-url", TELEGRAM_MOCK::baseUrl);
    }

    @AfterAll
    static void stopWireMock() {
        TELEGRAM_MOCK.stop();
    }

    @Autowired private ProcessTelegramUpdateUseCase processUpdate;

    @Autowired private ManageExternalSourcesUseCase manageExternalSources;

    @Autowired private IngestExternalMessageUseCase ingestExternalMessage;

    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void clean() {
        TELEGRAM_MOCK.resetAll();
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo("/bottest-bot-token/getChatMember"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"message_id\":9001}}")));
        jdbcTemplate.execute(
                """
                TRUNCATE TABLE outbox_tasks, worker_heartbeats, admin_audit_log,
                    whitelist, moderation_decisions, admin_alerts, risk_assessments,
                    evidence, leak_matches, external_messages, external_sources,
                    ad_fingerprints, group_messages, member_username_history,
                    members, processed_updates, api_idempotency_keys CASCADE
                """);
    }

    @Test
    void scenario14_processes5000GroupMessagesAnd10ExternalSourcesWithinLatencyTargets() {
        for (int s = 0; s < 10; s++) {
            manageExternalSources.registerOrReactivate(
                    new RegisterExternalSourceCommand(
                            -1009000L - s, "ext_src_" + s, "External Source " + s, "GROUP", null));
        }

        int totalMessages = 5000;
        long[] latenciesMs = new long[totalMessages];
        Instant baseTime = Instant.now().minusSeconds(3600);

        for (int i = 0; i < totalMessages; i++) {
            long userId = 1_000_000L + (i % 500);
            String text =
                    (i % 4 == 0)
                            ? "Odam bor 2 kishi Chustdan Toshkentga +99890"
                                    + String.format("%07d", 1000000 + i)
                            : "Chustdan Toshkentga mashina bor 2 ta joy bor";

            long startNs = System.nanoTime();
            processUpdate.process(
                    new TelegramUpdateCommand(
                            900_000L + i,
                            UpdateKind.MESSAGE,
                            MONITORED_GROUP_ID,
                            (long) (i + 1),
                            null,
                            new TelegramActor(userId, "user_" + (i % 500), "User", null, false),
                            text,
                            baseTime.plusSeconds(i / 2),
                            null,
                            true,
                            null));
            latenciesMs[i] = (System.nanoTime() - startNs) / 1_000_000L;
        }

        Arrays.sort(latenciesMs);
        long p99Ms = latenciesMs[(int) (totalMessages * 0.99)];
        assertThat(p99Ms).isLessThan(200L);

        // Verify matching throughput across 10 external sources
        long extStart = System.nanoTime();
        for (int s = 0; s < 10; s++) {
            for (int m = 0; m < 10; m++) {
                ingestExternalMessage.ingest(
                        new IngestExternalMessageCommand(
                                -1009000L - s,
                                100L + m,
                                9_999_000L + s,
                                "ext_bot_" + s,
                                "https://t.me/ext_src_" + s + "/" + (100 + m),
                                "Odam bor 2 kishi Chustdan Toshkentga +99890"
                                        + String.format("%07d", 1000000 + (m * 4)),
                                Instant.now()));
            }
        }
        long extElapsedMs = (System.nanoTime() - extStart) / 1_000_000L;
        assertThat(extElapsedMs).isLessThan(30_000L);
    }
}
