package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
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
 * Base of the end-to-end regression tests: a real PostgreSQL (Testcontainers), a WireMock Telegram
 * Bot API and helpers that drive the application only through its HTTP endpoints. All subclasses
 * share one application context, so WireMock is never stopped.
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
abstract class TelegramFlowTestSupport {

    protected static final WireMockServer TELEGRAM_MOCK =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    protected static final long MONITORED_GROUP_ID = -1001234567890L;
    protected static final long ADMIN_CHAT_ID = -1009876543210L;
    protected static final long EXTERNAL_GROUP_ID = -100777888111L;
    protected static final long ALERT_MESSAGE_ID = 7001L;
    protected static final String API = "/bottest-bot-token";

    protected static final String AD_ONE = "Odam bor 1 kishi Popdan Toshkentga 90 111 22 01";
    protected static final String AD_TWO = "Odam bor 2 kishi Chustdan Toshkentga 90 111 22 02";
    protected static final String AD_THREE = "Toshkentdan Popga 2 ta odam bor 90 111 22 03";
    protected static final String AD_FOUR = "Odam bor 3 kishi Toshkentdan Chustga 90 111 22 04";

    static {
        TELEGRAM_MOCK.start();
    }

    @DynamicPropertySource
    static void registerWireMockUrl(DynamicPropertyRegistry registry) {
        registry.add("anti-userbot.telegram.api-base-url", TELEGRAM_MOCK::baseUrl);
    }

    @Autowired protected TestRestTemplate restTemplate;
    @Autowired protected JdbcTemplate jdbcTemplate;
    @Autowired protected ManageExternalSourcesUseCase manageExternalSources;
    @Autowired protected AlertOutboxService outboxService;
    @Autowired protected CallbackTokenService callbackTokens;
    @Autowired protected AdminNotificationPort notificationPort;
    @Autowired protected DataRetentionScheduler retentionScheduler;
    @Autowired protected MeterRegistry meterRegistry;

    @BeforeEach
    void resetState() {
        finishDeliveriesOfThePreviousTest();
        TELEGRAM_MOCK.resetAll();
        jdbcTemplate.execute(
                """
                TRUNCATE TABLE outbox_tasks, worker_heartbeats, admin_audit_log,
                    detection_feedback, subscriptions, premium_requests,
                    user_preferences, revoked_jwt_tokens,
                    member_notes, client_chat_roles, monitored_chats,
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
        stubProfilePhotos(0);
        manageExternalSources.registerOrReactivate(
                new RegisterExternalSourceCommand(
                        EXTERNAL_GROUP_ID, "raqobat_taxi", "Raqobat Taxi", "GROUP", null));
    }

    /** The scheduler may still be sending what another test left; it must not land in this one. */
    private void finishDeliveriesOfThePreviousTest() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        Integer claimed;
        do {
            jdbcTemplate.update("DELETE FROM outbox_tasks WHERE status <> 'PROCESSING'");
            claimed =
                    jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM outbox_tasks WHERE status = 'PROCESSING'",
                            Integer.class);
        } while (claimed != null && claimed > 0 && System.nanoTime() < deadline);
    }

    protected UUID createDeliveredAlert(long originalPoster, long leaker, long updateIdBase) {
        long nowSec = Instant.now().getEpochSecond();
        String ad = "Odam bor 1 kishi Popdan Toshkentga 94 " + (originalPoster % 1000) + " 33 44";
        sendGroupMessage(updateIdBase, updateIdBase, originalPoster, "Orig", ad, nowSec - 40);
        ingest(updateIdBase, leaker, ad, Instant.ofEpochSecond(nowSec - 25));
        drainOutbox();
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

    /** Delivers everything that is due, whether this thread or the scheduler claims it. */
    protected void drainOutbox() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            outboxService.processPendingBatch();
            Integer open =
                    jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM outbox_tasks WHERE status = 'PROCESSING'"
                                    + " OR (status = 'PENDING' AND available_at <= now())",
                            Integer.class);
            if (open != null && open == 0) {
                return;
            }
        }
        throw new AssertionError("Outbox was not drained in time");
    }

    /** Bodies of all sendMessage calls in the order they were made. */
    protected static List<String> sentMessages() {
        return TELEGRAM_MOCK
                .findAll(postRequestedFor(urlPathEqualTo(API + "/sendMessage")))
                .stream()
                .sorted(Comparator.comparing(r -> r.getLoggedDate()))
                .map(r -> r.getBodyAsString())
                .toList();
    }

    protected static void stubProfilePhotos(int totalCount) {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getUserProfilePhotos"))
                        .willReturn(
                                json(
                                        "{\"ok\":true,\"result\":{\"total_count\":"
                                                + totalCount
                                                + ",\"photos\":[]}}")));
    }

    protected static void stubMemberStatus(String status) {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .willReturn(
                                json("{\"ok\":true,\"result\":{\"status\":\"" + status + "\"}}")));
    }

    protected String ban(UUID alertId) {
        return callbackTokens.sign(alertId, CallbackAction.BAN);
    }

    protected int activeBans(long telegramUserId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM moderation_decisions md JOIN members m ON m.id ="
                        + " md.member_id WHERE m.telegram_user_id = ? AND md.is_active_ban",
                Integer.class,
                telegramUserId);
    }

    protected String resolution(UUID alertId) {
        return jdbcTemplate.queryForObject(
                "SELECT resolution_status FROM admin_alerts WHERE id = ?", String.class, alertId);
    }

    protected String status(long telegramUserId) {
        return jdbcTemplate.queryForObject(
                "SELECT membership_status FROM members WHERE telegram_user_id = ?",
                String.class,
                telegramUserId);
    }

    protected String firstName(UUID memberId) {
        return jdbcTemplate.queryForObject(
                "SELECT first_name FROM members WHERE id = ?", String.class, memberId);
    }

    protected UUID insertMember(long telegramUserId, String firstName, Instant lastSeen) {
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

    protected double counter(String name, String tag, String value) {
        var c = meterRegistry.find(name).tag(tag, value).counter();
        return c == null ? 0.0 : c.count();
    }

    protected void stubOk(String method, String body) {
        TELEGRAM_MOCK.stubFor(post(urlPathEqualTo(API + method)).willReturn(json(body)));
    }

    protected static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(
            String body) {
        return aResponse().withHeader("Content-Type", "application/json").withBody(body);
    }

    protected void sendGroupMessage(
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

    protected void joinMember(long updateId, long userId, String username, long dateSec) {
        chatMember(updateId, userId, username, "left", "member", dateSec);
    }

    /** A join without username, which adds a weak-profile (C) signal. */
    protected void joinWithoutUsername(long updateId, long userId, long dateSec) {
        postWebhook(
                """
                {"update_id": %d, "chat_member": {
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Ali"},
                  "date": %d,
                  "old_chat_member": {"user": {"id": %d, "is_bot": false, "first_name": "Ali"},
                     "status": "left"},
                  "new_chat_member": {"user": {"id": %d, "is_bot": false, "first_name": "Ali"},
                     "status": "member"}}}
                """
                        .formatted(updateId, MONITORED_GROUP_ID, userId, dateSec, userId, userId));
    }

    protected void chatMember(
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

    protected void postCallback(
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

    protected void postWebhook(String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Telegram-Bot-Api-Secret-Token", "test-webhook-secret");
        ResponseEntity<Void> resp =
                restTemplate.postForEntity(
                        "/telegram/webhook", new HttpEntity<>(json, headers), Void.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    protected ResponseEntity<String> ingest(
            long msgId, Long authorId, String text, Instant publishedAt) {
        return ingest(msgId, authorId, text, publishedAt, false);
    }

    protected ResponseEntity<String> ingestEdited(
            long msgId, Long authorId, String text, Instant editedAt) {
        return ingest(msgId, authorId, text, editedAt, true);
    }

    protected ResponseEntity<String> ingestForward(
            long msgId, Long authorId, Long originUserId, String text, Instant publishedAt) {
        return ingest(msgId, authorId, text, publishedAt, false, originUserId);
    }

    private ResponseEntity<String> ingest(
            long msgId, Long authorId, String text, Instant publishedAt, boolean edited) {
        return ingest(msgId, authorId, text, publishedAt, edited, null);
    }

    private ResponseEntity<String> ingest(
            long msgId,
            Long authorId,
            String text,
            Instant publishedAt,
            boolean edited,
            Long forwardOriginUserId) {
        String json =
                """
                {"sourceChatId": %d, "messageId": %d, "externalAuthorId": %d,
                 "externalAuthorUsername": %s,
                 "messageLink": "https://t.me/raqobat_taxi/%d", "rawText": "%s",
                 "publishedAt": "%s", "edited": %b, "forwardOriginUserId": %d}
                """
                        .formatted(
                                EXTERNAL_GROUP_ID,
                                msgId,
                                authorId,
                                authorId == null ? "null" : "\"leak" + authorId + "\"",
                                msgId,
                                text,
                                publishedAt.toString(),
                                edited,
                                forwardOriginUserId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Secret", "test-internal-secret");
        return restTemplate.postForEntity(
                "/internal/v1/external-messages", new HttpEntity<>(json, headers), String.class);
    }
}
