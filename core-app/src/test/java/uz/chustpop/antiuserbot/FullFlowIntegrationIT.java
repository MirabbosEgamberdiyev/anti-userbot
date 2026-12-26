package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.admin.adapter.in.scheduler.DataRetentionScheduler;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertOutboxService;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertingService;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class FullFlowIntegrationIT {

    private static final WireMockServer TELEGRAM_MOCK =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    private static final String JWT_SECRET_B64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final long MONITORED_GROUP_ID = -1001234567890L;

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

    @Autowired private ObjectMapper objectMapper;

    @Autowired private AlertingService alertingService;

    @Autowired private AlertOutboxService outboxService;

    @Autowired private DataRetentionScheduler retentionScheduler;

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
                                                "{\"ok\":true,\"result\":{\"message_id\":7001}}")));
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/editMessageText"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"message_id\":7001}}")));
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
    }

    @Test
    void webhookVariants_internalWorkerEndpoints_and_dailyDigestFlow() throws Exception {
        long nowSec = Instant.now().getEpochSecond();

        // 1. Edited message, chat_join_request, message_reaction, ignored update, missing update_id
        ResponseEntity<Void> badWebhook =
                restTemplate.postForEntity(
                        "/telegram/webhook", new HttpEntity<>("{}", webhookHeaders()), Void.class);
        assertThat(badWebhook.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        postWebhook(
                """
                {"update_id":91001,"edited_message":{"message_id":101,"from":{"id":41001,"is_bot":false,"first_name":"EditUser","username":"edit_u"},"chat":{"id":%d,"type":"supergroup"},"date":%d,"edit_date":%d,"caption":"Odam bor 1 kishi Chustdan Toshkentga +998901110011"}}
                """
                        .formatted(MONITORED_GROUP_ID, nowSec - 20, nowSec - 10));

        // 5 joiners in 5 min wave + bio link -> B1 + C1 -> MEDIUM risk -> daily digest
        for (int i = 0; i < 5; i++) {
            long uid = 42000L + i;
            postWebhook(
                    """
                    {"update_id":%d,"chat_member":{"chat":{"id":%d,"type":"supergroup"},"from":{"id":%d,"is_bot":false,"first_name":"Wave%d"},"date":%d,"new_chat_member":{"user":{"id":%d,"is_bot":false,"first_name":"Wave%d"},"status":"member"}}}
                    """
                            .formatted(91100L + i, MONITORED_GROUP_ID, uid, i, nowSec - 5, uid, i));
        }
        postWebhook(
                """
                {"update_id":91200,"chat_join_request":{"chat":{"id":%d,"type":"supergroup"},"from":{"id":42004,"is_bot":false,"first_name":"Wave4"},"date":%d,"bio":"t.me/raqobat_taxi_bot"}}
                """
                        .formatted(MONITORED_GROUP_ID, nowSec - 2));
        postWebhook(
                """
                {"update_id":91201,"message_reaction":{"chat":{"id":%d,"type":"supergroup"},"message_id":101,"user":{"id":41001,"is_bot":false,"first_name":"EditUser"},"date":%d}}
                """
                        .formatted(MONITORED_GROUP_ID, nowSec - 1));
        postWebhook("{\"update_id\":91202}");

        String mediumLevel =
                jdbcTemplate.queryForObject(
                        "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id WHERE m.telegram_user_id = 42004 AND r.is_current = true",
                        String.class);
        assertThat(mediumLevel).isEqualTo("MEDIUM");

        // Daily digest sends MEDIUM report
        alertingService.sendDailyDigest();
        outboxService.processPendingBatch();
        TELEGRAM_MOCK.verify(
                1,
                postRequestedFor(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .withRequestBody(
                                com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath(
                                        "$.text",
                                        com.github.tomakehurst.wiremock.client.WireMock.containing(
                                                "Kunlik MEDIUM xavf hisoboti"))));

        // Internal active sources & heartbeat + /actuator/health/readiness
        String adminJwt = mintHs256Jwt("admin-1", List.of("ADMIN"), 100001L);
        ResponseEntity<String> createdSource =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100888777,\"username\":\"ext_src\",\"title\":\"ExtSrc\",\"sourceType\":\"GROUP\"}",
                                jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(createdSource.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        HttpHeaders internalHeaders = new HttpHeaders();
        internalHeaders.setContentType(MediaType.APPLICATION_JSON);
        internalHeaders.set("X-Internal-Secret", "test-internal-secret");

        ResponseEntity<String> activeSources =
                restTemplate.exchange(
                        "/internal/v1/external-sources/active",
                        HttpMethod.GET,
                        new HttpEntity<>(internalHeaders),
                        String.class);
        assertThat(activeSources.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(activeSources.getBody()).contains("ext_src");

        ResponseEntity<Void> hb =
                restTemplate.postForEntity(
                        "/internal/v1/monitor-worker/heartbeat",
                        new HttpEntity<>(
                                "{\"workerId\":\"w-1\",\"status\":\"UP\",\"activeSourcesCount\":1}",
                                internalHeaders),
                        Void.class);
        assertThat(hb.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> health = restTemplate.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void adminRestEndpoints_pagination_detail_decisions_settings_sources_stats_and_retention()
            throws Exception {
        String adminJwt = mintHs256Jwt("admin-1", List.of("ADMIN"), 100001L);
        String nonAdminJwt = mintHs256Jwt("rogue-admin", List.of("ADMIN"), 999999L);

        // Create external source, patch to PAUSED with If-Match, and delete
        ResponseEntity<String> createdResp =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100333444,\"username\":\"s_patch\",\"title\":\"SPatch\",\"sourceType\":\"CHANNEL\"}",
                                jsonBearer(adminJwt, "src-idem-1", null)),
                        String.class);
        assertThat(createdResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode srcJson = objectMapper.readTree(createdResp.getBody());
        UUID srcId = UUID.fromString(srcJson.get("id").asString());

        ResponseEntity<String> patched =
                restTemplate.exchange(
                        "/api/v1/external-sources/" + srcId,
                        HttpMethod.PATCH,
                        new HttpEntity<>(
                                "{\"status\":\"PAUSED\"}", jsonBearer(adminJwt, null, "\"0\"")),
                        String.class);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody()).contains("\"status\":\"PAUSED\"");

        ResponseEntity<Void> deleted =
                restTemplate.exchange(
                        "/api/v1/external-sources/" + srcId,
                        HttpMethod.DELETE,
                        new HttpEntity<>(jsonBearer(adminJwt, null, "\"1\"")),
                        Void.class);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Update settings validly with current ETag
        ResponseEntity<String> settingsGet =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.GET,
                        new HttpEntity<>(jsonBearer(adminJwt, null, null)),
                        String.class);
        String etag = settingsGet.getHeaders().getETag();
        String validUpdate =
                "{\"simhashMinSimilarity\":0.86,\"matchWindowHours\":24,\"a2MaxDelaySeconds\":30,"
                        + "\"a2MinCountIn24h\":3,\"b1JoinWindowMinutes\":5,\"b1MinWaveSize\":5,\"c2RecentJoinHours\":72}";
        ResponseEntity<String> updatedSettings =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.PUT,
                        new HttpEntity<>(validUpdate, jsonBearer(adminJwt, null, etag)),
                        String.class);
        assertThat(updatedSettings.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updatedSettings.getBody()).contains("0.86");

        // Trigger validation 400 ProblemDetail
        ResponseEntity<String> invalidSettings =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.PUT,
                        new HttpEntity<>(
                                "{\"simhashMinSimilarity\":0.10,\"matchWindowHours\":-1,\"a2MaxDelaySeconds\":30,\"a2MinCountIn24h\":3,\"b1JoinWindowMinutes\":5,\"b1MinWaveSize\":5,\"c2RecentJoinHours\":72}",
                                jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(invalidSettings.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidSettings.getBody()).contains("errors");

        // Seed 3 suspicious members -> test cursor pagination (limit=2) + detail + REST BAN + stats
        long nowSec = Instant.now().getEpochSecond();
        for (int i = 1; i <= 3; i++) {
            postWebhook(
                    """
                    {"update_id":%d,"chat_member":{"chat":{"id":%d,"type":"supergroup"},"from":{"id":%d,"is_bot":false,"first_name":"Susp%d"},"date":%d,"new_chat_member":{"user":{"id":%d,"is_bot":false,"first_name":"Susp%d"},"status":"member"}}}
                    """
                            .formatted(
                                    92000L + i,
                                    MONITORED_GROUP_ID,
                                    45000L + i,
                                    i,
                                    nowSec - 10,
                                    45000L + i,
                                    i));
        }

        ResponseEntity<String> page1 =
                restTemplate.exchange(
                        "/api/v1/suspicious-members?level=LOW&limit=2",
                        HttpMethod.GET,
                        new HttpEntity<>(jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(page1.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode page1Json = objectMapper.readTree(page1.getBody());
        assertThat(page1Json.get("items").size()).isEqualTo(2);
        String nextCursor = page1Json.get("nextCursor").asString();
        assertThat(nextCursor).isNotBlank();

        ResponseEntity<String> page2 =
                restTemplate.exchange(
                        "/api/v1/suspicious-members?level=LOW&limit=2&cursor=" + nextCursor,
                        HttpMethod.GET,
                        new HttpEntity<>(jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(objectMapper.readTree(page2.getBody()).get("items").size()).isEqualTo(1);

        ResponseEntity<String> detail =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/45001",
                        HttpMethod.GET,
                        new HttpEntity<>(jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detail.getBody()).contains("45001");

        ResponseEntity<String> notFoundDetail =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/99999999",
                        HttpMethod.GET,
                        new HttpEntity<>(jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(notFoundDetail.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Non-admin telegram_user_id in JWT cannot execute BAN -> 403 ProblemDetail
        ResponseEntity<String> forbiddenBan =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/45001/decisions",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"decision\":\"BAN\",\"reason\":\"test\"}",
                                jsonBearer(nonAdminJwt, "ban-unauth", null)),
                        String.class);
        assertThat(forbiddenBan.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Authorized admin executes BAN via REST API + Idempotency-Key replay
        ResponseEntity<String> restBan =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/45001/decisions",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"decision\":\"BAN\",\"reason\":\"confirmed userbot\"}",
                                jsonBearer(adminJwt, "ban-key-1", null)),
                        String.class);
        assertThat(restBan.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restBan.getBody()).contains("\"status\":\"BANNED\"");

        ResponseEntity<String> restBanReplay =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/45001/decisions",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"decision\":\"BAN\",\"reason\":\"confirmed userbot\"}",
                                jsonBearer(adminJwt, "ban-key-1", null)),
                        String.class);
        assertThat(restBanReplay.getBody()).isEqualTo(restBan.getBody());

        // Stats endpoint
        ResponseEntity<String> stats =
                restTemplate.exchange(
                        "/api/v1/stats/detection",
                        HttpMethod.GET,
                        new HttpEntity<>(jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(stats.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stats.getBody()).contains("\"bansCount\":1");

        // Retention scheduler deletes >90d transient rows but keeps fresh rows & append-only audit
        postWebhook(
                """
                {"update_id":92999,"message":{"message_id":999,"from":{"id":45002,"is_bot":false,"first_name":"Susp2"},"chat":{"id":%d,"type":"supergroup"},"date":%d,"text":"Salom hammaga"}}
                """
                        .formatted(MONITORED_GROUP_ID, nowSec - 10));
        jdbcTemplate.update(
                "UPDATE group_messages SET sent_at = now() - interval '100 days' WHERE message_id = 999");
        jdbcTemplate.update(
                "UPDATE processed_updates SET received_at = now() - interval '100 days' WHERE update_id = 92999");

        retentionScheduler.purgeExpiredTransientData();

        Integer remainingOldMsg =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM group_messages WHERE message_id = 999",
                        Integer.class);
        Integer auditCount =
                jdbcTemplate.queryForObject("SELECT count(*) FROM admin_audit_log", Integer.class);
        assertThat(remainingOldMsg).isZero();
        assertThat(auditCount).isGreaterThan(0);
    }

    @Test
    void outboxHandlesPermanentErrorAndTransientBackoffAndUnbanEdgeCases() throws Exception {
        // Outbox: 500 triggers transient backoff; 403 triggers permanent failure
        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .willReturn(aResponse().withStatus(500)));

        UUID noticeId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO outbox_tasks (id, task_type, aggregate_id, payload, status, attempts, available_at, created_at, updated_at, version)
                VALUES (?, 'SEND_NOTICE', ?, '{"chatId": -1009876543210, "text": "test"}'::jsonb, 'PENDING', 0, now() - interval '1 second', now(), now(), 0)
                """,
                noticeId,
                noticeId);
        outboxService.processPendingBatch();

        String statusAfter500 =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_tasks WHERE id = ?", String.class, noticeId);
        assertThat(statusAfter500).isEqualTo("PENDING");

        TELEGRAM_MOCK.stubFor(
                post(urlPathEqualTo("/bottest-bot-token/sendMessage"))
                        .willReturn(aResponse().withStatus(403).withBody("{\"ok\":false}")));
        jdbcTemplate.update(
                "UPDATE outbox_tasks SET available_at = now() - interval '1 second' WHERE id = ?",
                noticeId);
        outboxService.processPendingBatch();

        String statusAfter403 =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM outbox_tasks WHERE id = ?", String.class, noticeId);
        assertThat(statusAfter403).isEqualTo("FAILED");

        // Unban when not banned returns NOT_BANNED; Ban when member left returns MEMBER_NOT_ACTIVE
        long nowSec = Instant.now().getEpochSecond();
        postWebhook(
                """
                {"update_id":93001,"chat_member":{"chat":{"id":%d,"type":"supergroup"},"from":{"id":46001,"is_bot":false,"first_name":"LeftUser"},"date":%d,"new_chat_member":{"user":{"id":46001,"is_bot":false,"first_name":"LeftUser"},"status":"left"}}}
                """
                        .formatted(MONITORED_GROUP_ID, nowSec));
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo("/bottest-bot-token/getChatMember"))
                        .withQueryParam(
                                "user_id",
                                com.github.tomakehurst.wiremock.client.WireMock.equalTo("46001"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"left\"}}")));

        String adminJwt = mintHs256Jwt("admin-1", List.of("ADMIN"), 100001L);
        ResponseEntity<String> unbanNotBanned =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/46001/decisions",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"decision\":\"UNBAN\"}", jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(unbanNotBanned.getBody()).contains("NOT_BANNED");

        ResponseEntity<String> banLeftMember =
                restTemplate.exchange(
                        "/api/v1/suspicious-members/46001/decisions",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"decision\":\"BAN\"}", jsonBearer(adminJwt, null, null)),
                        String.class);
        assertThat(banLeftMember.getBody()).contains("MEMBER_NOT_ACTIVE");
    }

    private HttpHeaders webhookHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Telegram-Bot-Api-Secret-Token", "test-webhook-secret");
        return headers;
    }

    private void postWebhook(String json) {
        ResponseEntity<Void> resp =
                restTemplate.postForEntity(
                        "/telegram/webhook", new HttpEntity<>(json, webhookHeaders()), Void.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static HttpHeaders jsonBearer(String jwt, String idemKey, String ifMatch) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt);
        h.setContentType(MediaType.APPLICATION_JSON);
        if (idemKey != null) {
            h.set("Idempotency-Key", idemKey);
        }
        if (ifMatch != null) {
            h.set("If-Match", ifMatch);
        }
        return h;
    }

    private static String mintHs256Jwt(String subject, List<String> roles, Long telegramUserId)
            throws Exception {
        long now = Instant.now().getEpochSecond();
        String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
        String rolesJson =
                roles.stream()
                        .map(r -> "\"" + r + "\"")
                        .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        String payloadJson =
                "{\"iss\":\"anti-userbot\",\"sub\":\"%s\",\"roles\":%s,\"telegram_user_id\":%d,\"iat\":%d,\"exp\":%d}"
                        .formatted(subject, rolesJson, telegramUserId, now, now + 3600);

        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String signingInput =
                b64.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                        + "."
                        + b64.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));

        byte[] rawKey = Base64.getDecoder().decode(JWT_SECRET_B64);
        byte[] key32 = new byte[32];
        System.arraycopy(rawKey, 0, key32, 0, Math.min(rawKey.length, 32));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key32, "HmacSHA256"));
        String sig = b64.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }
}
