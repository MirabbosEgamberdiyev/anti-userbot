package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import uz.chustpop.antiuserbot.admin.adapter.in.scheduler.DataRetentionScheduler;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertOutboxService;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.RegisterExternalSourceCommand;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/**
 * Regression tests for the defects fixed in the 2026-12-23 production audit, against a real
 * PostgreSQL (Testcontainers) and a WireMock Telegram Bot API.
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class ProductionHardeningIT {

    private static final WireMockServer TELEGRAM_MOCK =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    private static final long MONITORED_GROUP_ID = -1001234567890L;
    private static final long ADMIN_CHAT_ID = -1009876543210L;
    private static final long EXTERNAL_GROUP_ID = -100777888111L;
    private static final long ALERT_MESSAGE_ID = 7001L;
    private static final String API = "/bottest-bot-token";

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
    @Autowired private AdminNotificationPort notificationPort;
    @Autowired private DataRetentionScheduler retentionScheduler;
    @Autowired private MeterRegistry meterRegistry;

    @BeforeEach
    void reset() {
        TELEGRAM_MOCK.resetAll();
        jdbcTemplate.execute(
                """
                TRUNCATE TABLE outbox_tasks, worker_heartbeats, admin_audit_log,
                    whitelist, moderation_decisions, admin_alerts, risk_assessments,
                    evidence, leak_matches, external_messages, external_sources,
                    ad_fingerprints, group_messages, member_username_history,
                    members, processed_updates, api_idempotency_keys CASCADE
                """);
        stubOk(
                "/sendMessage",
                "{\"ok\":true,\"result\":{\"message_id\":" + ALERT_MESSAGE_ID + "}}");
        stubOk("/editMessageText", "{\"ok\":true,\"result\":{\"message_id\":7001}}");
        stubOk("/answerCallbackQuery", "{\"ok\":true,\"result\":true}");
        stubOk("/banChatMember", "{\"ok\":true,\"result\":true}");
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(10)
                        .willReturn(json("{\"ok\":true,\"result\":{\"status\":\"member\"}}")));
        for (String adminId : List.of("100001", "100002")) {
            TELEGRAM_MOCK.stubFor(
                    get(urlPathEqualTo(API + "/getChatMember"))
                            .atPriority(8)
                            .withQueryParam(
                                    "user_id",
                                    com.github.tomakehurst.wiremock.client.WireMock.equalTo(
                                            adminId))
                            .willReturn(
                                    json(
                                            "{\"ok\":true,\"result\":{\"status\":\"administrator\"}}")));
        }
        manageExternalSources.registerOrReactivate(
                new RegisterExternalSourceCommand(
                        EXTERNAL_GROUP_ID, "raqobat_taxi", "Raqobat Taxi", "GROUP", null));
    }

    // ---------------------------------------------------------------- moderation

    @Test
    void banRejectedByTelegramIsReportedToAdminAndLeavesNoBanRow() {
        UUID alertId = createDeliveredAlert(81001L, 81002L, 5100L);
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/banChatMember"))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":400,\"description\":"
                                                        + "\"Bad Request: not enough rights to"
                                                        + " restrict/unrestrict chat member\"}")));
        double failuresBefore = counter("moderation_failures_total", "decision", "BAN");

        postCallback(5200L, "cb-ban-fail", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        assertThat(activeBans(81002L)).isZero();
        assertThat(resolution(alertId)).isEqualTo("OPEN");
        TELEGRAM_MOCK.verify(
                postRequestedFor(urlPathEqualTo(API + "/answerCallbackQuery"))
                        .withRequestBody(containing("not enough rights")));
        assertThat(counter("moderation_failures_total", "decision", "BAN"))
                .isEqualTo(failuresBefore + 1);

        // Rights fixed, admin presses BAN again (a new callback query): now it is applied.
        stubOk("/banChatMember", "{\"ok\":true,\"result\":true}");
        postCallback(5201L, "cb-ban-ok", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        assertThat(activeBans(81002L)).isEqualTo(1);
        assertThat(resolution(alertId)).isEqualTo("BANNED");
    }

    @Test
    void callbackTokenPressedOnAnotherMessageIsRejected() {
        UUID alertId = createDeliveredAlert(82001L, 82002L, 5300L);

        postCallback(5400L, "cb-foreign", 100001L, 999_999L, ban(alertId));

        assertThat(activeBans(82002L)).isZero();
        TELEGRAM_MOCK.verify(0, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));
        TELEGRAM_MOCK.verify(
                postRequestedFor(urlPathEqualTo(API + "/answerCallbackQuery"))
                        .withRequestBody(containing("tegishli emas")));
    }

    @Test
    void redeliveredBanCallbackUpdateBansOnlyOnce() {
        UUID alertId = createDeliveredAlert(83001L, 83002L, 5500L);

        postCallback(5600L, "cb-dup", 100001L, ALERT_MESSAGE_ID, ban(alertId));
        postCallback(5600L, "cb-dup", 100001L, ALERT_MESSAGE_ID, ban(alertId));

        TELEGRAM_MOCK.verify(1, postRequestedFor(urlPathEqualTo(API + "/banChatMember")));
        assertThat(activeBans(83002L)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- concurrency

    @Test
    void concurrentLeaksOfTheSameMemberCreateExactlyOneAlert() throws Exception {
        long leaker = 84009L;
        long nowSec = Instant.now().getEpochSecond();
        String[] ads = {
            "Odam bor 1 kishi Popdan Toshkentga 90 111 22 01",
            "Odam bor 2 kishi Chustdan Toshkentga 90 111 22 02",
            "Toshkentdan Popga 2 ta odam bor 90 111 22 03",
            "Odam bor 3 kishi Toshkentdan Chustga 90 111 22 04"
        };
        for (int i = 0; i < ads.length; i++) {
            sendGroupMessage(5700L + i, 300L + i, 84001L + i, "Orig" + i, ads[i], nowSec - 30);
        }
        joinMember(5790L, leaker, "leaker", nowSec - 3600);

        ExecutorService pool = Executors.newFixedThreadPool(ads.length);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<String>>> results = new ArrayList<>();
        for (int i = 0; i < ads.length; i++) {
            int idx = i;
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return ingest(
                                        900L + idx,
                                        leaker,
                                        ads[idx],
                                        Instant.ofEpochSecond(nowSec - 20 + idx));
                            }));
        }
        start.countDown();
        for (Future<ResponseEntity<String>> f : results) {
            assertThat(f.get(60, TimeUnit.SECONDS).getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        pool.shutdown();

        Integer alerts =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_alerts a JOIN members m ON m.id = a.member_id"
                                + " WHERE m.telegram_user_id = ?",
                        Integer.class,
                        leaker);
        assertThat(alerts).isEqualTo(1);
        Integer leaks =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM leak_matches WHERE external_author_id = ?",
                        Integer.class,
                        leaker);
        assertThat(leaks).isEqualTo(ads.length);
        String level =
                jdbcTemplate.queryForObject(
                        "SELECT a.risk_level FROM admin_alerts a JOIN members m ON m.id ="
                                + " a.member_id WHERE m.telegram_user_id = ?",
                        String.class,
                        leaker);
        assertThat(level).isEqualTo("CRITICAL");
    }

    // ---------------------------------------------------------------- false positives

    @Test
    void differentPassengersPostingTheSameGenericAdWithOwnPhonesAreNotLeaks() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(
                5900L,
                500L,
                87001L,
                "Ali",
                "Odam bor 1 kishi Chustdan Toshkentga 90 111 22 33",
                nowSec - 60);
        joinMember(5901L, 87002L, "vali", nowSec - 3600);

        // Another real passenger, same everyday wording, own number, 5 seconds later.
        ingest(
                950L,
                87002L,
                "Odam bor 1 kishi Chustdan Toshkentga 93 444 55 66",
                Instant.ofEpochSecond(nowSec - 55));

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM leak_matches WHERE external_author_id = 87002",
                                Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM admin_alerts", Integer.class))
                .isZero();
    }

    @Test
    void verbatimCopyOfALongAdIsALeakEvenWhenThePhoneWasReplaced() {
        long nowSec = Instant.now().getEpochSecond();
        String body =
                "Assalomu alaykum Chustdan Toshkentga 2 kishi bor ertalab soat 6 da oldi orindiq"
                        + " ayol kishi uchun iltimos tez aloqaga chiqing";
        sendGroupMessage(5910L, 510L, 87011L, "Ali", body + " 90 111 22 33", nowSec - 120);
        joinMember(5911L, 87012L, "broker", nowSec - 3600);

        ingest(960L, 87012L, body + " 99 000 11 22", Instant.ofEpochSecond(nowSec - 60));

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM leak_matches WHERE external_author_id = 87012",
                                Integer.class))
                .isEqualTo(1);
    }

    // ---------------------------------------------------------------- membership state

    @Test
    void messageDoesNotDowngradeKnownStatusAndRejoinUpdatesJoinedAt() {
        long user = 85001L;
        long t0 = Instant.now().minus(3, ChronoUnit.DAYS).getEpochSecond();
        joinMember(5800L, user, "first_name_user", t0);
        assertThat(status(user)).isEqualTo("MEMBER");

        sendGroupMessage(5801L, 400L, user, "Ali", "Salom hammaga", t0 + 60);
        assertThat(status(user)).isEqualTo("MEMBER");

        chatMember(5802L, user, "renamed_user", "member", "left", t0 + 120);
        assertThat(status(user)).isEqualTo("LEFT");

        long t1 = Instant.now().minus(1, ChronoUnit.HOURS).getEpochSecond();
        chatMember(5803L, user, "renamed_user", "left", "member", t1);
        assertThat(status(user)).isEqualTo("MEMBER");
        Timestamp joinedAt =
                jdbcTemplate.queryForObject(
                        "SELECT joined_at FROM members WHERE telegram_user_id = ?",
                        Timestamp.class,
                        user);
        assertThat(joinedAt.toInstant()).isEqualTo(Instant.ofEpochSecond(t1));
        String username =
                jdbcTemplate.queryForObject(
                        "SELECT current_username FROM members WHERE telegram_user_id = ?",
                        String.class,
                        user);
        assertThat(username).isEqualTo("renamed_user");
        Integer openHistory =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM member_username_history h JOIN members m ON m.id ="
                                + " h.member_id WHERE m.telegram_user_id = ? AND h.seen_until IS NULL",
                        Integer.class,
                        user);
        assertThat(openHistory).isEqualTo(1);
    }

    // ---------------------------------------------------------------- outbox

    @Test
    void multipartNoticeResumesAfterPartialFailureWithoutResendingAndScrubsPayload() {
        TELEGRAM_MOCK.resetMappings();
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage"))
                        .inScenario("parts")
                        .whenScenarioStateIs(Scenario.STARTED)
                        .willReturn(json("{\"ok\":true,\"result\":{\"message_id\":1}}"))
                        .willSetStateTo("second-fails"));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage"))
                        .inScenario("parts")
                        .whenScenarioStateIs("second-fails")
                        .willReturn(aResponse().withStatus(502))
                        .willSetStateTo("recovered"));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage"))
                        .inScenario("parts")
                        .whenScenarioStateIs("recovered")
                        .willReturn(json("{\"ok\":true,\"result\":{\"message_id\":2}}")));

        // Split at the line break (parts are at most 3900 chars): part 1 = A..., part 2 = B...
        String part1 = "A".repeat(3000);
        String part2 = "B".repeat(3000);
        notificationPort.sendToAdminChat(part1 + "\n" + part2);
        outboxService.processPendingBatch();

        Map<String, Object> afterFailure =
                jdbcTemplate.queryForMap(
                        "SELECT status, attempts, payload->>'sentParts' AS sent FROM outbox_tasks");
        assertThat(afterFailure.get("status")).isEqualTo("PENDING");
        assertThat(afterFailure.get("sent")).isEqualTo("1");

        jdbcTemplate.update("UPDATE outbox_tasks SET available_at = now() - interval '1 second'");
        outboxService.processPendingBatch();

        TELEGRAM_MOCK.verify(3, postRequestedFor(urlPathEqualTo(API + "/sendMessage")));
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo(API + "/sendMessage"))
                        .withRequestBody(containing("AAAA")));
        Map<String, Object> done =
                jdbcTemplate.queryForMap(
                        "SELECT status, payload::text AS payload FROM outbox_tasks");
        assertThat(done.get("status")).isEqualTo("COMPLETED");
        assertThat((String) done.get("payload")).contains("scrubbed").doesNotContain("AAAA");
    }

    @Test
    void rateLimitedNoticeIsDeferredWithoutConsumingAnAttempt() {
        TELEGRAM_MOCK.resetMappings();
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo(API + "/sendMessage"))
                        .willReturn(
                                aResponse()
                                        .withStatus(429)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":429,\"description\":"
                                                        + "\"Too Many Requests: retry after 7\","
                                                        + "\"parameters\":{\"retry_after\":7}}")));
        notificationPort.sendToAdminChat("Test xabar");

        outboxService.processPendingBatch();

        Map<String, Object> row =
                jdbcTemplate.queryForMap("SELECT status, attempts, available_at FROM outbox_tasks");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row.get("attempts")).intValue()).isZero();
        assertThat(((Timestamp) row.get("available_at")).toInstant())
                .isAfter(Instant.now().plusSeconds(4));
    }

    // ---------------------------------------------------------------- retention

    @Test
    void retentionRedactsOldAlertTextAndProfilesButKeepsBannedMembers() {
        UUID oldMember = insertMember(86001L, "Eski", Instant.now().minus(400, ChronoUnit.DAYS));
        UUID bannedMember =
                insertMember(86002L, "Banned", Instant.now().minus(400, ChronoUnit.DAYS));
        UUID recentMember = insertMember(86003L, "Yangi", Instant.now());
        Instant old = Instant.now().minus(400, ChronoUnit.DAYS);
        UUID oldAlert = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO admin_alerts (id, member_id, alert_window, window_expires_at,
                    risk_level, risk_score, admin_chat_id, delivery_status, resolution_status,
                    rendered_text, created_at, updated_at)
                VALUES (?, ?, 1, ?, 'HIGH', 80, ?, 'SENT', 'FALSE_POSITIVE',
                    'Shubhali: Eski +998901234567', ?, ?)
                """,
                oldAlert,
                oldMember,
                Timestamp.from(old),
                ADMIN_CHAT_ID,
                Timestamp.from(old),
                Timestamp.from(old));
        jdbcTemplate.update(
                """
                INSERT INTO moderation_decisions (id, member_id, decision_type,
                    decided_by_telegram_id, decided_by_actor, reason, is_active_ban, decided_at,
                    created_at, updated_at)
                VALUES (?, ?, 'BAN', 100001, 'admin', 'test', true, ?, ?, ?)
                """,
                UUID.randomUUID(),
                bannedMember,
                Timestamp.from(old),
                Timestamp.from(old),
                Timestamp.from(old));

        Map<String, Integer> purged = retentionScheduler.purgeExpiredTransientData();

        assertThat(purged).isNotEmpty();
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT rendered_text FROM admin_alerts WHERE id = ?",
                                String.class,
                                oldAlert))
                .doesNotContain("998901234567")
                .contains("retention");
        assertThat(firstName(oldMember)).isNull();
        assertThat(firstName(bannedMember)).isEqualTo("Banned");
        assertThat(firstName(recentMember)).isEqualTo("Yangi");
    }

    // ---------------------------------------------------------------- helpers

    private UUID createDeliveredAlert(long originalPoster, long leaker, long updateIdBase) {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Popdan Toshkentga 94 " + (originalPoster % 1000) + " 33 44";
        sendGroupMessage(updateIdBase, updateIdBase, originalPoster, "Orig", ad, nowSec - 40);
        ingest(updateIdBase, leaker, ad, Instant.ofEpochSecond(nowSec - 25));
        outboxService.processPendingBatch();
        UUID alertId =
                jdbcTemplate.queryForObject(
                        "SELECT a.id FROM admin_alerts a JOIN members m ON m.id = a.member_id"
                                + " WHERE m.telegram_user_id = ?",
                        UUID.class,
                        leaker);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT telegram_message_id FROM admin_alerts WHERE id = ?",
                                Long.class,
                                alertId))
                .isEqualTo(ALERT_MESSAGE_ID);
        return alertId;
    }

    private String ban(UUID alertId) {
        return callbackTokens.sign(alertId, CallbackAction.BAN);
    }

    private int activeBans(long telegramUserId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM moderation_decisions md JOIN members m ON m.id ="
                        + " md.member_id WHERE m.telegram_user_id = ? AND md.is_active_ban",
                Integer.class,
                telegramUserId);
    }

    private String resolution(UUID alertId) {
        return jdbcTemplate.queryForObject(
                "SELECT resolution_status FROM admin_alerts WHERE id = ?", String.class, alertId);
    }

    private String status(long telegramUserId) {
        return jdbcTemplate.queryForObject(
                "SELECT membership_status FROM members WHERE telegram_user_id = ?",
                String.class,
                telegramUserId);
    }

    private String firstName(UUID memberId) {
        return jdbcTemplate.queryForObject(
                "SELECT first_name FROM members WHERE id = ?", String.class, memberId);
    }

    private UUID insertMember(long telegramUserId, String firstName, Instant lastSeen) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO members (id, telegram_user_id, first_name, last_name, bio,
                    membership_status, first_seen_at, last_seen_at, created_at, updated_at)
                VALUES (?, ?, ?, 'Familiya', 'bio', 'MEMBER', ?, ?, ?, ?)
                """,
                id,
                telegramUserId,
                firstName,
                Timestamp.from(lastSeen),
                Timestamp.from(lastSeen),
                Timestamp.from(lastSeen),
                Timestamp.from(lastSeen));
        return id;
    }

    private double counter(String name, String tag, String value) {
        var c = meterRegistry.find(name).tag(tag, value).counter();
        return c == null ? 0.0 : c.count();
    }

    private void stubOk(String method, String body) {
        TELEGRAM_MOCK.stubFor(post(urlPathEqualTo(API + method)).willReturn(json(body)));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(
            String body) {
        return aResponse().withHeader("Content-Type", "application/json").withBody(body);
    }

    private void sendGroupMessage(
            long updateId, long msgId, long userId, String firstName, String text, long dateSec) {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d,
                  "from": {"id": %d, "is_bot": false, "first_name": "%s", "username": "u%d"},
                  "chat": {"id": %d, "type": "supergroup"}, "date": %d, "text": "%s"}}
                """
                        .formatted(
                                updateId,
                                msgId,
                                userId,
                                firstName,
                                userId,
                                MONITORED_GROUP_ID,
                                dateSec,
                                text));
    }

    private void joinMember(long updateId, long userId, String username, long dateSec) {
        chatMember(updateId, userId, username, "left", "member", dateSec);
    }

    private void chatMember(
            long updateId,
            long userId,
            String username,
            String oldStatus,
            String newStatus,
            long dateSec) {
        postWebhook(
                """
                {"update_id": %d, "chat_member": {
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Ali"},
                  "date": %d,
                  "old_chat_member": {"user": {"id": %d, "is_bot": false, "first_name": "Ali",
                     "username": "%s"}, "status": "%s"},
                  "new_chat_member": {"user": {"id": %d, "is_bot": false, "first_name": "Ali",
                     "username": "%s"}, "status": "%s"}}}
                """
                        .formatted(
                                updateId,
                                MONITORED_GROUP_ID,
                                userId,
                                dateSec,
                                userId,
                                username,
                                oldStatus,
                                userId,
                                username,
                                newStatus));
    }

    private void postCallback(
            long updateId, String cbId, long fromUserId, long msgId, String data) {
        postWebhook(
                """
                {"update_id": %d, "callback_query": {"id": "%s",
                  "from": {"id": %d, "is_bot": false, "first_name": "Admin", "username": "adm"},
                  "message": {"message_id": %d, "chat": {"id": %d, "type": "supergroup"}},
                  "data": "%s"}}
                """
                        .formatted(updateId, cbId, fromUserId, msgId, ADMIN_CHAT_ID, data));
    }

    private void postWebhook(String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Telegram-Bot-Api-Secret-Token", "test-webhook-secret");
        ResponseEntity<Void> resp =
                restTemplate.postForEntity(
                        "/telegram/webhook", new HttpEntity<>(json, headers), Void.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<String> ingest(
            long msgId, long authorId, String text, Instant publishedAt) {
        String json =
                """
                {"sourceChatId": %d, "messageId": %d, "externalAuthorId": %d,
                 "externalAuthorUsername": "leak%d",
                 "messageLink": "https://t.me/raqobat_taxi/%d", "rawText": "%s",
                 "publishedAt": "%s"}
                """
                        .formatted(
                                EXTERNAL_GROUP_ID,
                                msgId,
                                authorId,
                                authorId,
                                msgId,
                                text,
                                publishedAt.toString());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Secret", "test-internal-secret");
        return restTemplate.postForEntity(
                "/internal/v1/external-messages", new HttpEntity<>(json, headers), String.class);
    }
}
