package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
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
 * End-to-end PostgreSQL + WireMock integration tests for V22 enterprise capabilities: server-side
 * JWT logout revocation, real analytics & daily digest APIs, formula-safe CSV export with RBAC and
 * tenant isolation, canonical 7-state TDLib overview, and persisted 3-language preferences.
 */
class EnterprisePlatformV22IT extends TelegramFlowTestSupport {

    private static final long OWNER_ID = 100001L;
    private static final long ADMIN_ID = 100002L;
    private static final long CLIENT_ADMIN_ID = 660001L;
    private static final long CLIENT_VIEWER_ID = 660002L;
    private static final long OTHER_CLIENT_ID = 660099L;

    @Autowired private AdminAuthService authService;
    @Autowired private AdminBotCommandService botCommandService;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void serverSideLogoutImmediatelyRevokesOwnerAndAdminJwtWithoutAffectingOtherUsers() {
        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        String adminJwt = loginWithRole(ADMIN_ID, "ADMIN");

        // Both work before logout
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/system/overview",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(ownerJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/system/overview",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(adminJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // Logout OWNER -> revoked in DB & audited
        ResponseEntity<String> logoutResp =
                restTemplate.exchange(
                        "/api/v1/auth/logout",
                        HttpMethod.POST,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(logoutResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Revoked OWNER token immediately rejected on protected endpoints
        ResponseEntity<String> afterLogout =
                restTemplate.exchange(
                        "/api/v1/system/overview",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(afterLogout.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Repeating logout with already-revoked token returns 401 cleanly (cannot reuse)
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/auth/logout",
                                        HttpMethod.POST,
                                        new HttpEntity<>(bearer(ownerJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // ADMIN token is completely unaffected
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/system/overview",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(adminJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // Logout ADMIN -> also revoked
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/auth/logout",
                                        HttpMethod.POST,
                                        new HttpEntity<>(bearer(adminJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(adminJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        Integer auditRows =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'ADMIN_WEB_LOGOUT'",
                        Integer.class);
        assertThat(auditRows).isEqualTo(2);
    }

    @Test
    void analyticsAndDailyDigestReturnRealTenantScopedMetricsAndCanonicalTdlibDisabledState()
            throws Exception {
        UUID chatA = ensureActiveChat(-1008801001L, "Pop Chust A", "pop_chust_a");
        UUID chatB = ensureActiveChat(-1008801002L, "Other Tenant B", "other_tenant_b");
        grantClientRole(chatA, CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        grantClientRole(chatB, OTHER_CLIENT_ID, "CLIENT_ADMIN");

        seedMemberWithRiskAndAlert(chatA, 900001L, "spy_one", "CRITICAL", 88);
        seedMemberWithRiskAndAlert(chatA, 900002L, "spy_two", "HIGH", 64);

        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        String clientAJwt = loginWithRole(CLIENT_ADMIN_ID, "CLIENT_ADMIN");

        // Overview returns canonical DISABLED state (never UNKNOWN)
        ResponseEntity<String> overviewResp =
                restTemplate.exchange(
                        "/api/v1/system/overview?chatId=" + chatA,
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(overviewResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode overview = objectMapper.readTree(overviewResp.getBody());
        assertThat(overview.path("worker").path("status").asString()).isEqualTo("DISABLED");

        // Analytics returns real DB counts
        ResponseEntity<String> analyticsResp =
                restTemplate.exchange(
                        "/api/v1/stats/analytics?chatId=" + chatA + "&days=7",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientAJwt)),
                        String.class);
        assertThat(analyticsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode analytics = objectMapper.readTree(analyticsResp.getBody());
        assertThat(analytics.path("days").asInt()).isEqualTo(7);
        assertThat(analytics.path("riskDistribution").path("critical").asLong()).isEqualTo(1L);
        assertThat(analytics.path("riskDistribution").path("high").asLong()).isEqualTo(1L);
        assertThat(analytics.path("dailyTrends").size()).isEqualTo(7);

        // Cross-tenant analytics denied (403)
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/stats/analytics?chatId=" + chatB + "&days=7",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Daily Digest returns real 24h counts
        ResponseEntity<String> digestResp =
                restTemplate.exchange(
                        "/api/v1/reports/digest?chatId=" + chatA,
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientAJwt)),
                        String.class);
        assertThat(digestResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode digest = objectMapper.readTree(digestResp.getBody());
        assertThat(digest.path("stats24h").path("alertsTotal").asLong()).isEqualTo(2L);
        assertThat(digest.path("stats24h").path("criticalAlerts").asLong()).isEqualTo(1L);
        assertThat(digest.path("stats24h").path("highAlerts").asLong()).isEqualTo(1L);
        assertThat(digest.path("recentSuspects").size()).isEqualTo(2);
    }

    @Test
    void csvExportProtectsFormulaInjectionEnforcesRbacAndLogsAudit() {
        UUID chatA = ensureActiveChat(-1008802001L, "Export Test Group", "export_group");
        UUID chatB = ensureActiveChat(-1008802002L, "Foreign Group", "foreign_group");
        grantClientRole(chatA, CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        grantClientRole(chatA, CLIENT_VIEWER_ID, "CLIENT_VIEWER");
        grantClientRole(chatB, OTHER_CLIENT_ID, "CLIENT_ADMIN");

        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO members (id, monitored_chat_id, telegram_user_id, current_username,
                    first_name, last_name, has_profile_photo, joined_at, membership_status,
                    message_count, first_seen_at, last_seen_at, created_at, updated_at, version)
                VALUES (?, ?, 910001, 'formula_user', '=SUM(1,2)', '+cmd|calc', false, ?, 'MEMBER',
                    4, ?, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                chatA,
                Timestamp.from(now.minus(Duration.ofHours(3))),
                Timestamp.from(now.minus(Duration.ofHours(3))),
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));

        String clientAdminJwt = loginWithRole(CLIENT_ADMIN_ID, "CLIENT_ADMIN");
        String clientViewerJwt = loginWithRole(CLIENT_VIEWER_ID, "CLIENT_VIEWER");
        String otherClientJwt = loginWithRole(OTHER_CLIENT_ID, "CLIENT_ADMIN");

        // CLIENT_VIEWER gets 403 Forbidden
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatA + "/members/export",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientViewerJwt)),
                                        byte[].class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Cross-tenant CLIENT_ADMIN gets 403 Forbidden
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatA + "/members/export",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(otherClientJwt)),
                                        byte[].class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Authorized CLIENT_ADMIN succeeds with UTF-8 BOM & formula-neutralized cells
        ResponseEntity<byte[]> exportResp =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatA + "/members/export",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientAdminJwt)),
                        byte[].class);
        assertThat(exportResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        byte[] bytes = exportResp.getBody();
        assertThat(bytes).isNotNull();
        // UTF-8 BOM for Excel
        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(bytes[1]).isEqualTo((byte) 0xBB);
        assertThat(bytes[2]).isEqualTo((byte) 0xBF);
        String csv = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(csv).contains("telegram_user_id,username,display_name");
        assertThat(csv).contains("'=SUM(1,2)");
        assertThat(csv).contains(",4,false,");
        assertThat(csv).doesNotContain(",=SUM");

        Integer auditCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'MEMBERS_CSV_EXPORTED'",
                        Integer.class);
        assertThat(auditCount).isEqualTo(1);
    }

    @Test
    void crossGroupSuspectsRejectsNonOwnerAndOverflowingChatIdLists() {
        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        String adminJwt = loginWithRole(ADMIN_ID, "ADMIN");

        String twoIds = UUID.randomUUID() + "," + UUID.randomUUID();
        // ADMIN (non-OWNER) gets 403 Forbidden
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/owner/cross-group-suspects?chatIds=" + twoIds,
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(adminJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // > 20 chatIds returns 400 Bad Request
        StringBuilder twentyOne = new StringBuilder();
        for (int i = 0; i < 21; i++) {
            if (i > 0) twentyOne.append(',');
            twentyOne.append(UUID.randomUUID());
        }
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/owner/cross-group-suspects?chatIds=" + twentyOne,
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(ownerJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void languagePreferenceSyncsBetweenWebApiAndTelegramBotAcrossLanguages() throws Exception {
        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");

        // Default is uzl
        ResponseEntity<String> getDefault =
                restTemplate.exchange(
                        "/api/v1/preferences/language",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(getDefault.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(getDefault.getBody()).path("languageCode").asString())
                .isEqualTo("uzl");

        // Update via Web API to Russian
        ResponseEntity<String> putRu =
                restTemplate.exchange(
                        "/api/v1/preferences/language",
                        HttpMethod.PUT,
                        new HttpEntity<>(Map.of("languageCode", "ru"), bearer(ownerJwt)),
                        String.class);
        assertThat(putRu.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(objectMapper.readTree(putRu.getBody()).path("languageCode").asString())
                .isEqualTo("ru");

        // Switch via Telegram Bot HMAC callback to Uzbek Cyrillic (<= 64 bytes)
        String token = callbackTokens.signAdminCallback('Y', "set:uzc");
        assertThat(token.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(64);

        botCommandService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        991001L,
                        "cb-lang-uzc",
                        OWNER_ID,
                        "owner_admin",
                        ADMIN_CHAT_ID,
                        7001L,
                        token,
                        Instant.now()));

        // Persisted in PostgreSQL and immediately visible on Web API
        ResponseEntity<String> getUzc =
                restTemplate.exchange(
                        "/api/v1/preferences/language",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(objectMapper.readTree(getUzc.getBody()).path("languageCode").asString())
                .isEqualTo("uzc");

        // Bot edited message in Uzbek Cyrillic
        TELEGRAM_MOCK.verify(postRequestedFor(urlPathEqualTo(API + "/editMessageText")));
    }

    private UUID ensureActiveChat(long telegramChatId, String title, String username) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO monitored_chats (id, telegram_chat_id, chat_type, title, username,
                    status, bot_is_admin, bot_can_ban, created_at, updated_at, version)
                VALUES (?, ?, 'SUPERGROUP', ?, ?, 'ACTIVE', true, true, ?, ?, 0)
                """,
                id,
                telegramChatId,
                title,
                username,
                Timestamp.from(now),
                Timestamp.from(now));
        return id;
    }

    private void grantClientRole(UUID chatId, long userId, String role) {
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO client_chat_roles (id, monitored_chat_id, telegram_user_id,
                    telegram_username, display_name, role, status, granted_by_telegram_id,
                    created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                chatId,
                userId,
                "user_" + userId,
                "Client " + userId,
                role,
                OWNER_ID,
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private void seedMemberWithRiskAndAlert(
            UUID chatId, long tgId, String username, String riskLevel, int score) {
        UUID memberId = UUID.randomUUID();
        UUID assessmentId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO members (id, monitored_chat_id, telegram_user_id, current_username,
                    first_name, has_profile_photo, joined_at, membership_status,
                    first_seen_at, last_seen_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 'TestUser', false, ?, 'MEMBER', ?, ?, ?, ?, 0)
                """,
                memberId,
                chatId,
                tgId,
                username,
                Timestamp.from(now.minus(Duration.ofHours(2))),
                Timestamp.from(now.minus(Duration.ofHours(2))),
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
        jdbcTemplate.update(
                """
                INSERT INTO risk_assessments (id, monitored_chat_id, member_id, risk_level,
                    risk_score, explanation, is_current, assessed_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 'Test risk signal', true, ?, ?, ?, 0)
                """,
                assessmentId,
                chatId,
                memberId,
                riskLevel,
                score,
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
        jdbcTemplate.update(
                """
                INSERT INTO admin_alerts (id, monitored_chat_id, member_id, alert_window,
                    window_expires_at, risk_level, risk_score, admin_chat_id, delivery_status,
                    resolution_status, rendered_text, created_at, updated_at, version)
                VALUES (?, ?, ?, 1, ?, ?, ?, ?, 'SENT', 'OPEN', 'Test alert', ?, ?, 0)
                """,
                UUID.randomUUID(),
                chatId,
                memberId,
                Timestamp.from(now.plus(Duration.ofHours(24))),
                riskLevel,
                score,
                ADMIN_CHAT_ID,
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private String loginWithRole(long userId, String role) {
        IssuedCode issued = authService.issueOneTimeCode(userId, role);
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> resp =
                restTemplate.postForEntity(
                        "/api/v1/auth/token",
                        new HttpEntity<>(Map.of("code", issued.code()), h),
                        String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        try {
            return objectMapper.readTree(resp.getBody()).path("accessToken").asString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private HttpHeaders bearer(String jwt) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt);
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }
}
