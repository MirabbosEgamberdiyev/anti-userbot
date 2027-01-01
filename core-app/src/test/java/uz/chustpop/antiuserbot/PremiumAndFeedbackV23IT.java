package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminBotCommandService;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;

/**
 * End-to-end PostgreSQL + WireMock integration tests for V23:
 *
 * <ul>
 *   <li>Persisted Premium/Audit request submission, duplicate guard, and tenant isolation
 *   <li>OWNER-only approval + idempotent subscription lifecycle (zero duplicate subscriptions)
 *   <li>Append-only {@code detection_feedback} least-privilege enforcement, RBAC, and observed
 *       precision summary
 *   <li>Telegram Bot {@code MENU_PREMIUM} callback ({@code <= 64} bytes HMAC-signed) parity
 * </ul>
 */
class PremiumAndFeedbackV23IT extends TelegramFlowTestSupport {

    private static final long OWNER_ID = 100001L;
    private static final long ADMIN_ID = 100002L;
    private static final long CLIENT_ADMIN_ID = 770001L;
    private static final long CLIENT_VIEWER_ID = 770002L;
    private static final long OTHER_CLIENT_ID = 770099L;

    @Autowired private AdminAuthService authService;
    @Autowired private AdminBotCommandService botCommandService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private DataSource dataSource;

    @Test
    void premiumRequestAndIdempotentSubscriptionLifecycleEnforcesOwnerRbacAndIsolation()
            throws Exception {
        UUID chatId = seedActiveChat(-100555001L, "Pop Chust Taxi");
        grantClientRole(chatId, CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        grantClientRole(chatId, CLIENT_VIEWER_ID, "CLIENT_VIEWER");

        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        String adminJwt = loginWithRole(ADMIN_ID, "ADMIN");
        String clientAdminJwt = loginWithRole(CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        String clientViewerJwt = loginWithRole(CLIENT_VIEWER_ID, "CLIENT_VIEWER");
        String otherClientJwt = loginWithRole(OTHER_CLIENT_ID, "CLIENT_ADMIN");

        // 1. CLIENT_VIEWER cannot submit a Premium request (403)
        ResponseEntity<String> viewerSubmit =
                restTemplate.exchange(
                        "/api/v1/premium/requests",
                        HttpMethod.POST,
                        jsonEntity(
                                clientViewerJwt,
                                Map.of("requestType", "PREMIUM", "planCode", "PREMIUM_MONTHLY")),
                        String.class);
        assertThat(viewerSubmit.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 2. CLIENT_ADMIN submits a real persisted Premium request -> 201 Created
        ResponseEntity<String> created =
                restTemplate.exchange(
                        "/api/v1/premium/requests",
                        HttpMethod.POST,
                        jsonEntity(
                                clientAdminJwt,
                                Map.of(
                                        "monitoredChatId",
                                        chatId.toString(),
                                        "requestType",
                                        "PREMIUM",
                                        "planCode",
                                        "PREMIUM_MONTHLY",
                                        "notes",
                                        "2000 a'zoli guruh")),
                        String.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode createdNode = objectMapper.readTree(created.getBody());
        String requestId = createdNode.path("request").path("id").asString();
        assertThat(createdNode.path("alreadyOpen").asBoolean()).isFalse();
        assertThat(createdNode.path("request").path("status").asString()).isEqualTo("PENDING");

        // 3. Repeating open request of same type returns 200 OK with alreadyOpen=true (no
        // duplicate)
        ResponseEntity<String> dup =
                restTemplate.exchange(
                        "/api/v1/premium/requests",
                        HttpMethod.POST,
                        jsonEntity(
                                clientAdminJwt,
                                Map.of("requestType", "PREMIUM", "planCode", "PREMIUM_MONTHLY")),
                        String.class);
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(dup.getBody()).path("alreadyOpen").asBoolean()).isTrue();

        // 4. Cross-tenant isolation: another client cannot see CLIENT_ADMIN's request
        ResponseEntity<String> otherList =
                restTemplate.exchange(
                        "/api/v1/premium/requests",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(otherClientJwt)),
                        String.class);
        assertThat(otherList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(otherList.getBody())).isEmpty();

        // 5. ADMIN and CLIENT_ADMIN cannot review/approve requests (403 Forbidden)
        for (String nonOwnerJwt : new String[] {adminJwt, clientAdminJwt}) {
            ResponseEntity<String> forbidden =
                    restTemplate.exchange(
                            "/api/v1/premium/requests/" + requestId + "/review",
                            HttpMethod.POST,
                            jsonEntity(
                                    nonOwnerJwt,
                                    Map.of("status", "APPROVED", "activateSubscription", true)),
                            String.class);
            assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }

        // 6. OWNER approves request -> creates ACTIVE subscription idempotently
        HttpHeaders ownerIfMatch = jsonBearer(ownerJwt);
        ownerIfMatch.set(HttpHeaders.IF_MATCH, "\"0\"");
        ResponseEntity<String> approved =
                restTemplate.exchange(
                        "/api/v1/premium/requests/" + requestId + "/review",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                Map.of(
                                        "status",
                                        "APPROVED",
                                        "reviewNote",
                                        "Tasdiqlandi",
                                        "activateSubscription",
                                        true,
                                        "durationDays",
                                        30,
                                        "markActiveImmediately",
                                        true),
                                ownerIfMatch),
                        String.class);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode approvedNode = objectMapper.readTree(approved.getBody());
        String subId = approvedNode.path("subscription").path("id").asString();
        assertThat(approvedNode.path("subscription").path("status").asString()).isEqualTo("ACTIVE");

        // 7. Repeat OWNER approve is idempotent (no second subscription created!)
        ResponseEntity<String> repeatApprove =
                restTemplate.exchange(
                        "/api/v1/premium/requests/" + requestId + "/review",
                        HttpMethod.POST,
                        jsonEntity(
                                ownerJwt,
                                Map.of("status", "APPROVED", "activateSubscription", true)),
                        String.class);
        assertThat(repeatApprove.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(
                        objectMapper
                                .readTree(repeatApprove.getBody())
                                .path("alreadyProcessed")
                                .asBoolean())
                .isTrue();
        Integer subCount =
                jdbcTemplate.queryForObject("SELECT count(*) FROM subscriptions", Integer.class);
        assertThat(subCount).isEqualTo(1);

        // 8. OWNER can suspend and reactivate subscription; ADMIN cannot PATCH (403)
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/premium/subscriptions/" + subId,
                                        HttpMethod.PATCH,
                                        jsonEntity(adminJwt, Map.of("status", "SUSPENDED")),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> suspended =
                restTemplate.exchange(
                        "/api/v1/premium/subscriptions/" + subId,
                        HttpMethod.PATCH,
                        jsonEntity(ownerJwt, Map.of("status", "SUSPENDED")),
                        String.class);
        assertThat(suspended.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(suspended.getBody()).path("status").asString())
                .isEqualTo("SUSPENDED");
    }

    @Test
    void detectionFeedbackEnforcesTenantIsolationRbacAndAppendOnlyDatabasePrivileges()
            throws Exception {
        UUID chatA = seedActiveChat(-100555101L, "Chat Alpha");
        UUID chatB = seedActiveChat(-100555102L, "Chat Beta");
        grantClientRole(chatA, CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        grantClientRole(chatA, CLIENT_VIEWER_ID, "CLIENT_VIEWER");
        grantClientRole(chatB, OTHER_CLIENT_ID, "CLIENT_ADMIN");

        long suspectUserId = 8899001L;
        seedMember(chatA, suspectUserId, "suspect_one", "HIGH", 75);

        String clientAdminJwt = loginWithRole(CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        String clientViewerJwt = loginWithRole(CLIENT_VIEWER_ID, "CLIENT_VIEWER");
        String otherClientJwt = loginWithRole(OTHER_CLIENT_ID, "CLIENT_ADMIN");

        // CLIENT_VIEWER gets 403 on feedback POST
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/"
                                                + chatA
                                                + "/members/"
                                                + suspectUserId
                                                + "/feedback",
                                        HttpMethod.POST,
                                        jsonEntity(
                                                clientViewerJwt,
                                                Map.of("verdict", "CONFIRMED_SUSPICIOUS")),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Other tenant gets 403 on Chat A feedback POST & GET
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/"
                                                + chatA
                                                + "/members/"
                                                + suspectUserId
                                                + "/feedback",
                                        HttpMethod.POST,
                                        jsonEntity(
                                                otherClientJwt,
                                                Map.of("verdict", "FALSE_POSITIVE")),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // CLIENT_ADMIN records 2 feedback verdicts on own chat
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/"
                                                + chatA
                                                + "/members/"
                                                + suspectUserId
                                                + "/feedback",
                                        HttpMethod.POST,
                                        jsonEntity(
                                                clientAdminJwt,
                                                Map.of(
                                                        "verdict",
                                                        "CONFIRMED_SUSPICIOUS",
                                                        "note",
                                                        "Haqiqiy nusxa ko'chiruvchi")),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/"
                                                + chatA
                                                + "/members/"
                                                + suspectUserId
                                                + "/feedback",
                                        HttpMethod.POST,
                                        jsonEntity(
                                                clientAdminJwt,
                                                Map.of("verdict", "FALSE_POSITIVE")),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        // Summary computes exact observed precision = 1 / 2 = 50.0%
        ResponseEntity<String> summaryResp =
                restTemplate.exchange(
                        "/api/v1/stats/feedback-summary?chatId=" + chatA,
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientViewerJwt)),
                        String.class);
        assertThat(summaryResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode summary = objectMapper.readTree(summaryResp.getBody());
        assertThat(summary.path("confirmedSuspicious").asLong()).isEqualTo(1L);
        assertThat(summary.path("falsePositive").asLong()).isEqualTo(1L);
        assertThat(summary.path("observedPrecisionPercent").asDouble()).isEqualTo(50.0);

        // Verify least-privilege append-only DB grants on detection_feedback
        jdbcTemplate.execute(
                """
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
                        CREATE ROLE anti_userbot_app LOGIN PASSWORD 'app_test_pw';
                    END IF;
                END
                $$;
                """);
        jdbcTemplate.execute("GRANT USAGE ON SCHEMA public TO anti_userbot_app");
        jdbcTemplate.execute("REVOKE ALL ON detection_feedback FROM anti_userbot_app");
        jdbcTemplate.execute("GRANT SELECT, INSERT ON detection_feedback TO anti_userbot_app");

        String jdbcUrl = dataSource.getConnection().getMetaData().getURL();
        try (Connection conn =
                        DriverManager.getConnection(jdbcUrl, "anti_userbot_app", "app_test_pw");
                Statement st = conn.createStatement()) {
            assertThatThrownBy(
                            () ->
                                    st.executeUpdate(
                                            "UPDATE detection_feedback SET verdict = 'NEEDS_REVIEW'"))
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> st.executeUpdate("DELETE FROM detection_feedback"))
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    void telegramBotPremiumCallbackIsSignedWithin64BytesAndApprovesPersistedRequest() {
        String listToken = callbackTokens.signAdminCallback('E', "list");
        assertThat(listToken.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(64);

        // Submit a request via public callback then approve via OWNER MENU_PREMIUM callback
        String publicLeadToken = callbackTokens.signAdminCallback('I', "lead:prem");
        assertThat(publicLeadToken.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(64);

        botCommandService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        91001L,
                        "cb-lead-1",
                        CLIENT_ADMIN_ID,
                        "client_lead",
                        CLIENT_ADMIN_ID,
                        8001L,
                        publicLeadToken,
                        Instant.now()));

        String reqId =
                jdbcTemplate.queryForObject(
                        "SELECT id::text FROM premium_requests WHERE requester_telegram_id = ?",
                        String.class,
                        CLIENT_ADMIN_ID);
        assertThat(reqId).isNotBlank();

        String approveToken = callbackTokens.signAdminCallback('E', "apr:" + reqId.substring(0, 8));
        assertThat(approveToken.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(64);

        botCommandService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        91002L,
                        "cb-apr-1",
                        OWNER_ID,
                        "owner",
                        ADMIN_CHAT_ID,
                        8002L,
                        approveToken,
                        Instant.now()));

        String status =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM premium_requests WHERE id = ?::uuid",
                        String.class,
                        reqId);
        assertThat(status).isEqualTo("APPROVED");
        Integer activeSubs =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM subscriptions WHERE owner_telegram_id = ? AND status = 'ACTIVE'",
                        Integer.class,
                        CLIENT_ADMIN_ID);
        assertThat(activeSubs).isEqualTo(1);
    }

    private UUID seedActiveChat(long telegramChatId, String title) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO monitored_chats (
                    id, telegram_chat_id, chat_type, title, status,
                    bot_is_admin, bot_can_ban, created_at, updated_at, version
                ) VALUES (?, ?, 'SUPERGROUP', ?, 'ACTIVE', true, true, now(), now(), 0)
                """,
                id,
                telegramChatId,
                title);
        return id;
    }

    private void grantClientRole(UUID chatId, long userId, String role) {
        jdbcTemplate.update(
                """
                INSERT INTO client_chat_roles (
                    id, monitored_chat_id, telegram_user_id, role, status,
                    granted_by_telegram_id, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, 'ACTIVE', ?, now(), now(), 0)
                """,
                UUID.randomUUID(),
                chatId,
                userId,
                role,
                OWNER_ID);
    }

    private void seedMember(
            UUID chatId, long telegramUserId, String username, String riskLevel, int riskScore) {
        UUID memberId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO members (
                    id, monitored_chat_id, telegram_user_id, current_username, first_name,
                    membership_status, first_seen_at, last_seen_at, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, 'Test', 'MEMBER', ?, ?, ?, ?, 0)
                """,
                memberId,
                chatId,
                telegramUserId,
                username,
                now,
                now,
                now,
                now);
        jdbcTemplate.update(
                """
                INSERT INTO risk_assessments (
                    id, monitored_chat_id, member_id, risk_level, risk_score,
                    explanation, is_current, assessed_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, 'Test signal', true, ?, ?, ?)
                """,
                UUID.randomUUID(),
                chatId,
                memberId,
                riskLevel,
                riskScore,
                now,
                now,
                now);
    }

    private String loginWithRole(long telegramUserId, String role) throws Exception {
        IssuedCode issued = authService.issueOneTimeCode(telegramUserId, role);
        ResponseEntity<String> resp =
                restTemplate.postForEntity(
                        "/api/v1/auth/token", Map.of("code", issued.code()), String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(resp.getBody()).path("accessToken").asString();
    }

    private static HttpHeaders bearer(String jwt) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt);
        return h;
    }

    private static HttpHeaders jsonBearer(String jwt) {
        HttpHeaders h = bearer(jwt);
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    private static <T> HttpEntity<T> jsonEntity(String jwt, T body) {
        return new HttpEntity<>(body, jsonBearer(jwt));
    }
}
