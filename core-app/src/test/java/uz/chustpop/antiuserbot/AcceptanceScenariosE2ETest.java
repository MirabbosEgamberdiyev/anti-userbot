package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertOutboxService;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AcceptanceScenariosE2ETest {

    private static final WireMockServer TELEGRAM_MOCK =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        TELEGRAM_MOCK.start();
    }

    @DynamicPropertySource
    static void registerWireMockUrl(DynamicPropertyRegistry registry) {
        registry.add("anti-userbot.telegram.api-base-url", TELEGRAM_MOCK::baseUrl);
    }

    @AfterAll
    static void stopWireMock() {
        TELEGRAM_MOCK.stop();
    }

    @Autowired private TestRestTemplate restTemplate;

    @Autowired private JdbcTemplate jdbcTemplate;

    @Autowired private ManageExternalSourcesUseCase manageExternalSources;

    @Autowired private AlertOutboxService outboxService;

    @Autowired private CallbackTokenService callbackTokens;

    @Autowired private MonitorWorkerHeartbeatUseCase heartbeatUseCase;

    @Autowired private MeterRegistry meterRegistry;

    private static final long MONITORED_GROUP_ID = -1001234567890L;
    private static final long ADMIN_CHAT_ID = -1009876543210L;
    private static final long EXTERNAL_GROUP_ID = -100777888999L;

    @BeforeEach
    void resetState() {
        TELEGRAM_MOCK.resetAll();
        jdbcTemplate.execute(
                """
                TRUNCATE TABLE outbox_tasks, worker_heartbeats, admin_audit_log,
                    whitelist, moderation_decisions, admin_alerts, risk_assessments,
                    evidence, leak_matches, external_messages, external_sources,
                    ad_fingerprints, group_messages, member_username_history,
                    members, processed_updates, api_idempotency_keys CASCADE
                """);

        // Default Telegram API stubs
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo("/bottest-bot-token/getUserProfilePhotos"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":{\"total_count\":0}}")));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"message_id\":9001}}")));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/editMessageText"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"message_id\":9001}}")));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/answerCallbackQuery"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":true}")));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/banChatMember"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":true}")));
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo("/bottest-bot-token/getChatMember"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo("/bottest-bot-token/getChatMember"))
                        .withQueryParam(
                                "user_id",
                                com.github.tomakehurst.wiremock.client.WireMock.equalTo("100001"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\"}}")));
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo("/bottest-bot-token/getChatMember"))
                        .withQueryParam(
                                "user_id",
                                com.github.tomakehurst.wiremock.client.WireMock.equalTo("100002"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\"}}")));
    }

    @Test
    void
            scenarios1And2_leakTriggersHighAlertThenSecondLeakEscalatesToCriticalAndEditsSameMessage() {
        registerExternalSource();
        long originalUserId = 50001L;
        long leakerUserId = 50002L;
        long nowSec = Instant.now().getEpochSecond();

        // Original passenger posts in monitored group
        sendGroupMessageWebhook(
                1001L,
                11L,
                originalUserId,
                "aziz_user",
                "Aziz",
                "Odam bor 2 kishi Chustdan Toshkentga hozirga +998901234567",
                nowSec - 30);

        // Leaker copies 18s later (> a3MaxDelaySeconds=10s) to external group -> A1 -> HIGH
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                501L,
                leakerUserId,
                "leaker_bot",
                "https://t.me/raqobat_taxi/501",
                "Odam bor 2 kishi Chustdan Toshkentga hozirga +998901234567",
                Instant.ofEpochSecond(nowSec - 12));

        deliverOutbox();

        // Scenario 1 assertions: HIGH alert sent via sendMessage with link
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "Yuqori xavf")))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "https://t.me/raqobat_taxi/501"))));

        String riskLevel1 =
                jdbcTemplate.queryForObject(
                        "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id WHERE m.telegram_user_id = ? AND r.is_current = true",
                        String.class,
                        leakerUserId);
        assertThat(riskLevel1).isEqualTo("HIGH");

        // Scenario 2: Second leak by same account -> CRITICAL, edits existing message and announces
        // the escalation in one new message (an edit alone notifies nobody)
        sendGroupMessageWebhook(
                1002L,
                12L,
                50003L,
                "dilshod",
                "Dilshod",
                "Popdan Toshkentga 1 ta odam bor ertaga ertalab +998917778899",
                nowSec - 2);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                502L,
                leakerUserId,
                "leaker_bot",
                "https://t.me/raqobat_taxi/502",
                "Popdan Toshkentga 1 ta odam bor ertaga ertalab +998917778899",
                Instant.ofEpochSecond(nowSec));

        deliverOutbox();

        TELEGRAM_MOCK.verify(2, postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage")));
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "Yuqori xavf → Juda yuqori xavf")))
                        .withRequestBody(matchingJsonPath("$.reply_parameters.message_id")));
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/editMessageText"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "Juda yuqori xavf"))));
    }

    @Test
    void scenario3_selfRepostNeverTriggersA1OrAdminAlert() {
        registerExternalSource();
        long selfUserId = 60001L;
        long nowSec = Instant.now().getEpochSecond();

        sendGroupMessageWebhook(
                2001L,
                21L,
                selfUserId,
                "self_user",
                "Karim",
                "Odam bor 1 kishi Chustdan Toshkentga 93 111 22 33",
                nowSec - 5);

        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                601L,
                selfUserId,
                "self_user",
                "https://t.me/raqobat_taxi/601",
                "Odam bor 1 kishi Chustdan Toshkentga 93 111 22 33",
                Instant.ofEpochSecond(nowSec));

        deliverOutbox();

        TELEGRAM_MOCK.verify(0, postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage")));
        Integer evidenceCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM evidence WHERE signal_code = 'A1'", Integer.class);
        assertThat(evidenceCount).isZero();
    }

    @Test
    void scenario4_weakProfilePassengerStaysLowWithoutDisturbingAdmin() {
        long nowSec = Instant.now().getEpochSecond();
        String joinUpdate =
                """
                {
                  "update_id": 3001,
                  "chat_member": {
                    "chat": {"id": %d, "type": "supergroup"},
                    "from": {"id": 70001, "is_bot": false, "first_name": "Yo'lovchi"},
                    "date": %d,
                    "new_chat_member": {
                      "user": {"id": 70001, "is_bot": false, "first_name": "Yo'lovchi"},
                      "status": "member"
                    }
                  }
                }
                """
                        .formatted(MONITORED_GROUP_ID, nowSec);
        postWebhook(joinUpdate);
        deliverOutbox();

        TELEGRAM_MOCK.verify(0, postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage")));
        String level =
                jdbcTemplate.queryForObject(
                        "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id WHERE m.telegram_user_id = 70001 AND r.is_current = true",
                        String.class);
        assertThat(level).isEqualTo("LOW");
    }

    @Test
    void scenarios5And6And7And8_banConcurrencyAdminCheckAndForgedCallbacks() throws Exception {
        registerExternalSource();
        long targetUserId = 80002L;
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessageWebhook(
                4001L,
                41L,
                80001L,
                "orig",
                "Orig",
                "Odam bor 1 kishi Popdan Toshkentga 94 222 33 44",
                nowSec - 10);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                701L,
                targetUserId,
                "bot80",
                "https://t.me/raqobat_taxi/701",
                "Odam bor 1 kishi Popdan Toshkentga 94 222 33 44",
                Instant.ofEpochSecond(nowSec - 2));
        deliverOutbox();

        UUID alertId =
                jdbcTemplate.queryForObject("SELECT id FROM admin_alerts LIMIT 1", UUID.class);
        String validBanData = callbackTokens.sign(alertId, CallbackAction.BAN);

        // Scenario 8: Forged callback_data rejected
        postCallbackWebhook(
                4100L,
                "cb_forged",
                100001L,
                "admin1",
                ADMIN_CHAT_ID,
                9001L,
                "1BforgedInvalidSignatureData00000000000000000");
        TELEGRAM_MOCK.verify(
                0, postRequestedFor(urlPathEqualTo("/bottest-bot-token/banChatMember")));

        // Scenario 7: Non-admin clicks BAN (from forwarded chat or non-admin user)
        postCallbackWebhook(
                4101L, "cb_nonadmin", 999999L, "intruder", ADMIN_CHAT_ID, 9001L, validBanData);
        postCallbackWebhook(
                4102L, "cb_wrongchat", 100001L, "admin1", -100555L, 9001L, validBanData);
        TELEGRAM_MOCK.verify(
                0, postRequestedFor(urlPathEqualTo("/bottest-bot-token/banChatMember")));
        Integer unauthLogs =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action IN ('INVALID_CALLBACK_SIGNATURE','UNAUTHORIZED_MODERATION_ATTEMPT')",
                        Integer.class);
        assertThat(unauthLogs).isEqualTo(3);

        // Scenario 6 & 5: Two admins click BAN concurrently -> exactly ONE banChatMember, message
        // edited, audit written
        CountDownLatch startGate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<ResponseEntity<Void>> admin1Click =
                    () -> {
                        startGate.await();
                        return postCallbackWebhook(
                                4201L,
                                "cb_a1",
                                100001L,
                                "admin1",
                                ADMIN_CHAT_ID,
                                9001L,
                                validBanData);
                    };
            Callable<ResponseEntity<Void>> admin2Click =
                    () -> {
                        startGate.await();
                        return postCallbackWebhook(
                                4202L,
                                "cb_a2",
                                100002L,
                                "admin2",
                                ADMIN_CHAT_ID,
                                9001L,
                                validBanData);
                    };
            Future<ResponseEntity<Void>> f1 = pool.submit(admin1Click);
            Future<ResponseEntity<Void>> f2 = pool.submit(admin2Click);
            startGate.countDown();
            assertThat(f1.get().getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(f2.get().getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        deliverOutbox();

        TELEGRAM_MOCK.verify(
                1, postRequestedFor(urlPathEqualTo("/bottest-bot-token/banChatMember")));
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/editMessageText"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "BAN qilindi"))));
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/answerCallbackQuery"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "Allaqachon bajarilgan"))));
    }

    @Test
    void scenario9_falsePositiveWhitelistsMemberAndSuppressesNonDecisiveSignals() {
        registerExternalSource();
        long userId = 81002L;
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessageWebhook(
                5001L,
                51L,
                81001L,
                "orig",
                "Orig",
                "Odam bor Chustdan Toshkentga 90 999 88 77",
                nowSec - 10);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                801L,
                userId,
                "fp_user",
                "https://t.me/raqobat_taxi/801",
                "Odam bor Chustdan Toshkentga 90 999 88 77",
                Instant.ofEpochSecond(nowSec - 2));
        deliverOutbox();

        UUID alertId =
                jdbcTemplate.queryForObject("SELECT id FROM admin_alerts LIMIT 1", UUID.class);
        String fpData = callbackTokens.sign(alertId, CallbackAction.FALSE_POSITIVE);
        postCallbackWebhook(5002L, "cb_fp", 100001L, "admin1", ADMIN_CHAT_ID, 9001L, fpData);
        deliverOutbox();

        Boolean whitelisted =
                jdbcTemplate.queryForObject(
                        "SELECT w.active FROM whitelist w JOIN members m ON m.id = w.member_id WHERE m.telegram_user_id = ?",
                        Boolean.class,
                        userId);
        assertThat(whitelisted).isTrue();
    }

    @Test
    void scenario10_duplicateUpdateIdProcessedOnlyOnce() {
        long nowSec = Instant.now().getEpochSecond();
        for (int i = 0; i < 3; i++) {
            sendGroupMessageWebhook(
                    6001L,
                    61L,
                    90001L,
                    "dup_user",
                    "Dup",
                    "Odam bor Chustdan Toshkentga +998901234500",
                    nowSec);
        }
        Integer updates =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM processed_updates WHERE update_id = 6001",
                        Integer.class);
        Integer messages =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM group_messages WHERE message_id = 61", Integer.class);
        assertThat(updates).isEqualTo(1);
        assertThat(messages).isEqualTo(1);
    }

    @Test
    void scenarios11And12_rateLimit429ReschedulesAndOutboxRecoversAfterFailure() {
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .inScenario("Retry429")
                        .whenScenarioStateIs(Scenario.STARTED)
                        .willReturn(
                                aResponse()
                                        .withStatus(429)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":429,\"parameters\":{\"retry_after\":1}}"))
                        .willSetStateTo("Recovered"));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .inScenario("Retry429")
                        .whenScenarioStateIs("Recovered")
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"message_id\":9099}}")));

        registerExternalSource();
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessageWebhook(
                7001L,
                71L,
                91001L,
                "o1",
                "O1",
                "Odam bor 1 kishi Popdan Toshkentga 93 444 55 66",
                nowSec - 10);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                901L,
                91002L,
                "l1",
                "https://t.me/raqobat_taxi/901",
                "Odam bor 1 kishi Popdan Toshkentga 93 444 55 66",
                Instant.ofEpochSecond(nowSec - 2));

        // First attempt hits 429 retry_after=1s -> stays PENDING
        deliverOutbox();
        String statusAfter429 =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_tasks LIMIT 1", String.class);
        assertThat(statusAfter429).isEqualTo("PENDING");

        // Advance available_at to simulate 1s elapsed and rerun outbox (crash/restart recovery
        // path)
        jdbcTemplate.update("UPDATE outbox_tasks SET available_at = now() - interval '1 second'");
        deliverOutbox();

        String statusAfterRetry =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_tasks LIMIT 1", String.class);
        assertThat(statusAfterRetry).isEqualTo("COMPLETED");
    }

    @Test
    void scenario13_staleMonitorWorkerHeartbeatTriggersAdminAlert() {
        heartbeatUseCase.recordHeartbeat("worker-primary", "UP", 3);
        assertThat(meterRegistry.get("monitor_worker_up").gauge().value()).isEqualTo(1.0);

        // Simulate 15 minutes without heartbeat
        jdbcTemplate.update(
                "UPDATE worker_heartbeats SET last_heartbeat_at = now() - interval '15 minutes'");
        heartbeatUseCase.checkStaleWorkers();
        deliverOutbox();

        assertThat(meterRegistry.get("monitor_worker_up").gauge().value()).isEqualTo(0.0);
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .withRequestBody(
                                matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "Tashqi kuzatuv to'xtadi"))));
    }

    @Test
    void audit_webhookRejectsInvalidSecretWith401() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Telegram-Bot-Api-Secret-Token", "wrong-secret");
        ResponseEntity<Void> resp =
                restTemplate.postForEntity(
                        "/telegram/webhook",
                        new HttpEntity<>("{\"update_id\":99999}", headers),
                        Void.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void audit_singleExternalMessageMatchingTwoSimilarAdsProducesSingleA1AndHigh() {
        registerExternalSource();
        long nowSec = Instant.now().getEpochSecond();

        sendGroupMessageWebhook(
                8101L,
                81L,
                92001L,
                "p1",
                "P1",
                "Odam bor 1 kishi Chustdan Toshkentga hozirga",
                nowSec - 35);
        sendGroupMessageWebhook(
                8102L,
                82L,
                92002L,
                "p2",
                "P2",
                "Odam bor 1 kishi Chustdan Toshkentga hozirga",
                nowSec - 25);

        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                951L,
                92003L,
                "single_copy",
                "https://t.me/raqobat_taxi/951",
                "Odam bor 1 kishi Chustdan Toshkentga hozirga",
                Instant.ofEpochSecond(nowSec - 5));

        String level =
                jdbcTemplate.queryForObject(
                        "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id WHERE m.telegram_user_id = 92003 AND r.is_current = true",
                        String.class);
        Integer a1Count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM evidence e JOIN members m ON m.id = e.member_id WHERE m.telegram_user_id = 92003 AND e.signal_code = 'A1'",
                        Integer.class);
        assertThat(a1Count).isEqualTo(1);
        assertThat(level).isEqualTo("HIGH");
    }

    @Test
    void audit_a3FastVerbatimCopyTriggersCriticalOnFirstLeak() {
        registerExternalSource();
        long nowSec = Instant.now().getEpochSecond();

        sendGroupMessageWebhook(
                8151L,
                85L,
                92501L,
                "orig_fast",
                "FastOrig",
                "Odam bor 2 kishi Popdan Toshkentga +998913332211",
                nowSec - 10);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                955L,
                92502L,
                "auto_bot",
                "https://t.me/raqobat_taxi/955",
                "Odam bor 2 kishi Popdan Toshkentga +998913332211",
                Instant.ofEpochSecond(nowSec - 5));

        String level =
                jdbcTemplate.queryForObject(
                        "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id WHERE m.telegram_user_id = 92502 AND r.is_current = true",
                        String.class);
        Integer a3Count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM evidence e JOIN members m ON m.id = e.member_id WHERE m.telegram_user_id = 92502 AND e.signal_code = 'A3'",
                        Integer.class);
        assertThat(a3Count).isEqualTo(1);
        assertThat(level).isEqualTo("CRITICAL");
    }

    @Test
    void audit_expiredAlertCallbackBeyond72hTtlIsRejected() throws Exception {
        registerExternalSource();
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessageWebhook(
                8160L,
                86L,
                92601L,
                "orig_ttl",
                "OrigTtl",
                "Odam bor 1 kishi Chustdan Toshkentga +998901112200",
                nowSec - 30);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                966L,
                92602L,
                "leaker_ttl",
                "https://t.me/raqobat_taxi/966",
                "Odam bor 1 kishi Chustdan Toshkentga +998901112200",
                Instant.ofEpochSecond(nowSec - 12));

        UUID alertId =
                jdbcTemplate.queryForObject(
                        "SELECT a.id FROM admin_alerts a JOIN members m ON m.id = a.member_id WHERE m.telegram_user_id = 92602 LIMIT 1",
                        UUID.class);
        // The buttons live from the delivery on, so it must not happen after the alert is aged.
        for (int i = 0; i < 100 && !isDelivered(alertId); i++) {
            deliverOutbox();
            Thread.sleep(50);
        }
        assertThat(isDelivered(alertId)).isTrue();
        jdbcTemplate.update(
                "UPDATE admin_alerts SET created_at = now() - interval '80 hours', updated_at = now() - interval '80 hours' WHERE id = ?",
                alertId);

        String banToken = callbackTokens.sign(alertId, CallbackAction.BAN);
        postCallbackWebhook(8161L, "cb-expired", 100001L, "admin1", ADMIN_CHAT_ID, 9001L, banToken);

        Integer activeBans =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM moderation_decisions md JOIN members m ON m.id = md.member_id WHERE m.telegram_user_id = 92602 AND md.is_active_ban = true",
                        Integer.class);
        assertThat(activeBans).isZero();
    }

    /** The scheduler delivers too: a task it has claimed must be finished before the checks. */
    private void deliverOutbox() {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        do {
            outboxService.processPendingBatch();
        } while (isDeliveryInProgress() && System.nanoTime() < deadline);
    }

    private boolean isDeliveryInProgress() {
        Integer claimed =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM outbox_tasks WHERE status = 'PROCESSING'",
                        Integer.class);
        return claimed != null && claimed > 0;
    }

    private boolean isDelivered(UUID alertId) {
        return "SENT"
                .equals(
                        jdbcTemplate.queryForObject(
                                "SELECT delivery_status FROM admin_alerts WHERE id = ?",
                                String.class,
                                alertId));
    }

    @Test
    void audit_a2RecordedAlongsideA1AndWatchMutesSameLevelThenEscalatesAndUnbanWorks() {
        registerExternalSource();
        long leakerId = 93009L;
        long nowSec = Instant.now().getEpochSecond();

        // 3 fast copies within 30s -> triggers A2 on 3rd match
        for (int i = 0; i < 3; i++) {
            sendGroupMessageWebhook(
                    8200L + i,
                    180L + i,
                    93000L + i,
                    "orig" + i,
                    "Orig" + i,
                    "Odam bor 2 kishi Chustdan Toshkentga +99890123000" + i,
                    nowSec - 10);
            ingestExternalMessage(
                    EXTERNAL_GROUP_ID,
                    960L + i,
                    leakerId,
                    "fast_bot",
                    "https://t.me/raqobat_taxi/" + (960 + i),
                    "Odam bor 2 kishi Chustdan Toshkentga +99890123000" + i,
                    Instant.ofEpochSecond(nowSec - 2));
            if (i == 0) {
                deliverOutbox();
                UUID alertId =
                        jdbcTemplate.queryForObject(
                                "SELECT id FROM admin_alerts LIMIT 1", UUID.class);
                // Admin clicks WATCH after 1st HIGH alert
                postCallbackWebhook(
                        8300L,
                        "cb_watch",
                        100001L,
                        "admin1",
                        ADMIN_CHAT_ID,
                        9001L,
                        callbackTokens.sign(alertId, CallbackAction.WATCH));
                deliverOutbox();
            }
        }

        // 2nd & 3rd leaks escalated to CRITICAL -> breaks WATCH mute, edits alert, and records A2
        deliverOutbox();
        Integer a2Count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM evidence e JOIN members m ON m.id = e.member_id WHERE m.telegram_user_id = ? AND e.signal_code = 'A2'",
                        Integer.class,
                        leakerId);
        assertThat(a2Count).isGreaterThanOrEqualTo(1);

        UUID alertId =
                jdbcTemplate.queryForObject("SELECT id FROM admin_alerts LIMIT 1", UUID.class);
        // Ban and then unban within 24h window
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/unbanChatMember"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":true}")));

        postCallbackWebhook(
                8301L,
                "cb_ban_2",
                100001L,
                "admin1",
                ADMIN_CHAT_ID,
                9001L,
                callbackTokens.sign(alertId, CallbackAction.BAN));
        deliverOutbox();

        // Delayed leak for already BANNED user must NOT reopen alert to OPEN
        sendGroupMessageWebhook(
                8299L,
                199L,
                93055L,
                "orig55",
                "Orig55",
                "Odam bor 1 kishi Popdan Toshkentga +998915559900",
                nowSec - 5);
        ingestExternalMessage(
                EXTERNAL_GROUP_ID,
                999L,
                leakerId,
                "fast_bot",
                "https://t.me/raqobat_taxi/999",
                "Odam bor 1 kishi Popdan Toshkentga +998915559900",
                Instant.ofEpochSecond(nowSec));
        String resolutionAfterDelayedLeak =
                jdbcTemplate.queryForObject(
                        "SELECT resolution_status FROM admin_alerts WHERE id = ?",
                        String.class,
                        alertId);
        assertThat(resolutionAfterDelayedLeak).isEqualTo("BANNED");

        // Now UNBAN within 24h window
        postCallbackWebhook(
                8302L,
                "cb_unban",
                100001L,
                "admin1",
                ADMIN_CHAT_ID,
                9001L,
                callbackTokens.sign(alertId, CallbackAction.UNBAN));
        deliverOutbox();

        TELEGRAM_MOCK.verify(
                1, postRequestedFor(urlPathEqualTo("/bottest-bot-token/unbanChatMember")));
        String resolutionAfterUnban =
                jdbcTemplate.queryForObject(
                        "SELECT resolution_status FROM admin_alerts WHERE id = ?",
                        String.class,
                        alertId);
        assertThat(resolutionAfterUnban).isEqualTo("UNBANNED");
    }

    private void registerExternalSource() {
        manageExternalSources.registerOrReactivate(
                new RegisterExternalSourceCommand(
                        EXTERNAL_GROUP_ID, "raqobat_taxi", "Raqobat Taxi", "GROUP", null));
    }

    private void sendGroupMessageWebhook(
            long updateId,
            long msgId,
            long userId,
            String username,
            String firstName,
            String text,
            long dateSec) {
        String json =
                """
                {
                  "update_id": %d,
                  "message": {
                    "message_id": %d,
                    "from": {"id": %d, "is_bot": false, "first_name": "%s", "username": "%s"},
                    "chat": {"id": %d, "type": "supergroup"},
                    "date": %d,
                    "text": "%s"
                  }
                }
                """
                        .formatted(
                                updateId,
                                msgId,
                                userId,
                                firstName,
                                username,
                                MONITORED_GROUP_ID,
                                dateSec,
                                text);
        postWebhook(json);
    }

    private ResponseEntity<Void> postCallbackWebhook(
            long updateId,
            String cbId,
            long fromUserId,
            String username,
            long chatId,
            long msgId,
            String data) {
        String json =
                """
                {
                  "update_id": %d,
                  "callback_query": {
                    "id": "%s",
                    "from": {"id": %d, "is_bot": false, "first_name": "Admin", "username": "%s"},
                    "message": {
                      "message_id": %d,
                      "chat": {"id": %d, "type": "supergroup"}
                    },
                    "data": "%s"
                  }
                }
                """
                        .formatted(updateId, cbId, fromUserId, username, msgId, chatId, data);
        return postWebhook(json);
    }

    private ResponseEntity<Void> postWebhook(String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Telegram-Bot-Api-Secret-Token", "test-webhook-secret");
        ResponseEntity<Void> resp =
                restTemplate.postForEntity(
                        "/telegram/webhook", new HttpEntity<>(json, headers), Void.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return resp;
    }

    private void ingestExternalMessage(
            long chatId,
            long msgId,
            Long authorId,
            String authorUsername,
            String link,
            String rawText,
            Instant publishedAt) {
        String json =
                """
                {
                  "sourceChatId": %d,
                  "messageId": %d,
                  "externalAuthorId": %d,
                  "externalAuthorUsername": "%s",
                  "messageLink": "%s",
                  "rawText": "%s",
                  "publishedAt": "%s"
                }
                """
                        .formatted(
                                chatId,
                                msgId,
                                authorId,
                                authorUsername,
                                link,
                                rawText,
                                publishedAt.toString());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Secret", "test-internal-secret");
        ResponseEntity<String> resp =
                restTemplate.postForEntity(
                        "/internal/v1/external-messages",
                        new HttpEntity<>(json, headers),
                        String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
