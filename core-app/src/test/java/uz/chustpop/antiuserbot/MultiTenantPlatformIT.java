package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import uz.chustpop.antiuserbot.admin.application.usecase.MonitoredChatOnboardingService;

/**
 * End-to-end PostgreSQL + WireMock verification of Multi-Tenant onboarding, OWNER approval gate,
 * 100% member control (BAN/UNBAN/MUTE/UNMUTE/KICK/WATCH/WHITELIST/NOTE/BULK), cross-tenant
 * isolation, instant JWT revocation, and CLIENT_VIEWER read-only enforcement.
 */
class MultiTenantPlatformIT extends TelegramFlowTestSupport {

    private static final long OWNER_ID = 100001L;
    private static final long CLIENT_A_ID = 550001L;
    private static final long CLIENT_B_ID = 550002L;
    private static final long VIEWER_A_ID = 550003L;
    private static final long CHAT_A_TG = -1008810001L;
    private static final long CHAT_B_TG = -1008810002L;
    private static final long REJECTED_TG = -1008810003L;

    @Autowired private AdminAuthService authService;
    @Autowired private MonitoredChatOnboardingService onboardingService;
    @Autowired private ObjectMapper objectMapper;

    private long nextUpdate = 9_100_000L;

    @BeforeEach
    void stubTelegramModerationEndpoints() {
        stubOk("/unbanChatMember", "{\"ok\":true,\"result\":true}");
        stubOk("/restrictChatMember", "{\"ok\":true,\"result\":true}");
        stubOk("/leaveChat", "{\"ok\":true,\"result\":true}");
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getMe"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"id\":4242,\"username\":\"PosbonOnlineBot\"}}")));
        stubChatInfo(CHAT_A_TG, "Mijoz A Guruhi", "supergroup");
        stubChatInfo(CHAT_B_TG, "Mijoz B Kanali", "supergroup");
        stubChatInfo(REJECTED_TG, "Spam Guruh", "supergroup");
        // Default target user status is regular member; bot (4242) is admin with Ban right.
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(5)
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\",\"can_restrict_members\":true}}")));
    }

    @Test
    void selfServiceOnboardingBlocksTrackingUntilOwnerApprovesAndEnforcesRejectCooldown()
            throws Exception {
        // 1. Stranger (CLIENT_A) adds bot to CHAT_A -> PENDING_APPROVAL, 0 messages tracked.
        sendBotAdded(
                CHAT_A_TG, "Mijoz A Guruhi", "supergroup", CLIENT_A_ID, "client_a", "Client A");
        assertThat(callsTo("/leaveChat")).isZero();
        String status =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                        String.class,
                        CHAT_A_TG);
        assertThat(status).isEqualTo("PENDING_APPROVAL");
        UUID chatAId =
                jdbcTemplate.queryForObject(
                        "SELECT id FROM monitored_chats WHERE telegram_chat_id = ?",
                        UUID.class,
                        CHAT_A_TG);

        sendChatMessage(CHAT_A_TG, 10, 77001L, "user1", "Salom e'lon");
        assertThat(countMessages(CHAT_A_TG)).isZero();
        assertThat(countMembers(chatAId)).isZero();

        // 2. OWNER approves CHAT_A with CLIENT_ADMIN role for requester
        String ownerJwt = loginAs(OWNER_ID, "OWNER");
        ResponseEntity<String> approveRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/approve",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"requesterRole\":\"CLIENT_ADMIN\"}",
                                jsonBearer(ownerJwt, null, null)),
                        String.class);
        assertThat(approveRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approveRes.getBody()).contains("\"status\":\"ACTIVE\"");

        // 3. Now messages in CHAT_A ARE tracked and CLIENT_A sees Client Hub on /start
        sendChatMessage(CHAT_A_TG, 11, 77001L, "user1", "Odam bor Chustdan Toshkentga");
        assertThat(countMessages(CHAT_A_TG)).isEqualTo(1);
        assertThat(countMembers(chatAId)).isEqualTo(1);

        sendPrivateCommand(CLIENT_A_ID, "client_a", "/start");
        drainOutbox();
        assertThat(sentMessages())
                .anyMatch(
                        m -> m.contains("Guruh Boshqaruv Markazi") && m.contains("Mijoz A Guruhi"));

        // 4. Reject flow + 24h anti-spam cooldown: re-adding immediately leaves without pinging
        // OWNER
        sendBotAdded(REJECTED_TG, "Spam Guruh", "supergroup", 888001L, "spammer", "Spammer");
        UUID rejectedId =
                jdbcTemplate.queryForObject(
                        "SELECT id FROM monitored_chats WHERE telegram_chat_id = ?",
                        UUID.class,
                        REJECTED_TG);
        ResponseEntity<String> rejectRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + rejectedId + "/reject",
                        HttpMethod.POST,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(rejectRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(callsTo("/leaveChat")).isEqualTo(1);

        drainOutbox();
        int outboxBeforeReadd = sentMessages().size();
        sendBotAdded(REJECTED_TG, "Spam Guruh", "supergroup", 888001L, "spammer", "Spammer");
        drainOutbox();
        assertThat(callsTo("/leaveChat")).isEqualTo(2);
        assertThat(sentMessages()).hasSize(outboxBeforeReadd);
    }

    @Test
    void clientAdminHasFullMemberControlAndProtectsGroupAdminsAndOwners() throws Exception {
        String ownerJwt = loginAs(OWNER_ID, "OWNER");
        UUID chatAId =
                createActiveChatAndAssignClient(
                        ownerJwt, CHAT_A_TG, "Mijoz A", CLIENT_A_ID, "CLIENT_ADMIN");
        String clientAJwt = loginAs(CLIENT_A_ID, "CLIENT_ADMIN");

        // Seed 3 members in Chat A: normal target, bulk targets, and a group admin target
        long target1 = 701001L;
        long target2 = 701002L;
        long groupAdminTarget = 701099L;
        sendChatMessage(CHAT_A_TG, 101, target1, "target_one", "Salom 1");
        sendChatMessage(CHAT_A_TG, 102, target2, "target_two", "Salom 2");
        sendChatMessage(CHAT_A_TG, 103, groupAdminTarget, "grp_adm", "Admin xabar");

        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("user_id", equalTo(String.valueOf(groupAdminTarget)))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\"}}")));

        // 1. Directory returns all 3 members with KPIs
        ResponseEntity<String> dirRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/members",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientAJwt)),
                        String.class);
        assertThat(dirRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode dirJson = objectMapper.readTree(dirRes.getBody());
        assertThat(dirJson.path("items")).hasSize(3);
        assertThat(dirJson.path("stats").path("totalMembers").asInt()).isEqualTo(3);

        // 2. MUTE (1h) -> restrictChatMember(can_send_messages=false, until_date)
        ResponseEntity<String> muteRes =
                postDecision(
                        clientAJwt,
                        chatAId,
                        target1,
                        "{\"decision\":\"MUTE\",\"durationHours\":1,\"reason\":\"Spam\"}");
        assertThat(muteRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(muteRes.getBody()).contains("\"status\":\"MUTED\"");
        TELEGRAM_MOCK.verify(
                postRequestedFor(urlPathEqualTo(API + "/restrictChatMember"))
                        .withRequestBody(containing("\"can_send_messages\":false"))
                        .withRequestBody(containing("\"until_date\"")));

        // 3. UNMUTE -> restrictChatMember(can_send_messages=true)
        ResponseEntity<String> unmuteRes =
                postDecision(
                        clientAJwt,
                        chatAId,
                        target1,
                        "{\"decision\":\"UNMUTE\",\"reason\":\"Kecha\"}");
        assertThat(unmuteRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unmuteRes.getBody()).contains("\"status\":\"UNMUTED\"");

        // 4. KICK -> banChatMember + unbanChatMember
        ResponseEntity<String> kickRes =
                postDecision(
                        clientAJwt,
                        chatAId,
                        target1,
                        "{\"decision\":\"KICK\",\"reason\":\"Ogohlantirish\"}");
        assertThat(kickRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(kickRes.getBody()).contains("\"status\":\"KICKED\"");

        // 5. Timed BAN (24h) + UNBAN
        ResponseEntity<String> banRes =
                postDecision(
                        clientAJwt,
                        chatAId,
                        target1,
                        "{\"decision\":\"BAN\",\"durationHours\":24,\"reason\":\"Userbot\"}");
        assertThat(banRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(banRes.getBody()).contains("\"status\":\"BANNED\"");

        ResponseEntity<String> unbanRes =
                postDecision(
                        clientAJwt,
                        chatAId,
                        target1,
                        "{\"decision\":\"UNBAN\",\"reason\":\"Xato\"}");
        assertThat(unbanRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unbanRes.getBody()).contains("\"status\":\"UNBANNED\"");

        // 6. NOTE + WHITELIST + Member Detail
        ResponseEntity<String> noteRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/members/" + target1 + "/notes",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"noteText\":\"Tekshirilgan haydovchi\"}",
                                jsonBearer(clientAJwt, null, null)),
                        String.class);
        assertThat(noteRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<String> wlRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/members/" + target1 + "/whitelist",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"reason\":\"Tanish\"}", jsonBearer(clientAJwt, null, null)),
                        String.class);
        assertThat(wlRes.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> detRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/members/" + target1,
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientAJwt)),
                        String.class);
        assertThat(detRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detRes.getBody())
                .contains("Tekshirilgan haydovchi")
                .contains("\"whitelisted\":true");

        // 7. BULK decision (WATCH on target1 + target2)
        ResponseEntity<String> bulkRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/members/bulk-decisions",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramUserIds\":["
                                        + target1
                                        + ","
                                        + target2
                                        + "],\"decision\":\"WATCH\",\"reason\":\"Bulk watch\"}",
                                jsonBearer(clientAJwt, UUID.randomUUID().toString(), null)),
                        String.class);
        assertThat(bulkRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bulkRes.getBody()).contains("\"succeeded\":2");

        // 8. Group admin target is protected from BAN/MUTE/KICK
        ResponseEntity<String> protectedBan =
                postDecision(clientAJwt, chatAId, groupAdminTarget, "{\"decision\":\"BAN\"}");
        assertThat(protectedBan.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(protectedBan.getBody()).contains("TARGET_PROTECTED");

        // 9. All actions audited
        List<String> auditedActions =
                jdbcTemplate.queryForList(
                        "SELECT action FROM admin_audit_log WHERE target_telegram_user_id = ?",
                        String.class,
                        target1);
        assertThat(auditedActions).contains("MUTE", "UNMUTE", "KICK", "BAN", "UNBAN", "WATCH");
    }

    @Test
    void enforcesStrictCrossTenantIsolationInstantRevocationAndViewerReadOnly() throws Exception {
        String ownerJwt = loginAs(OWNER_ID, "OWNER");
        UUID chatAId =
                createActiveChatAndAssignClient(
                        ownerJwt, CHAT_A_TG, "Mijoz A", CLIENT_A_ID, "CLIENT_ADMIN");
        UUID chatBId =
                createActiveChatAndAssignClient(
                        ownerJwt, CHAT_B_TG, "Mijoz B", CLIENT_B_ID, "CLIENT_ADMIN");

        // Also assign VIEWER_A on Chat A
        restTemplate.exchange(
                "/api/v1/chats/" + chatAId + "/clients",
                HttpMethod.POST,
                new HttpEntity<>(
                        "{\"telegramUserId\":" + VIEWER_A_ID + ",\"role\":\"CLIENT_VIEWER\"}",
                        jsonBearer(ownerJwt, null, null)),
                String.class);

        // Same Telegram user (777001) exists independently in BOTH Chat A and Chat B
        sendChatMessage(CHAT_A_TG, 201, 777001L, "shared_user", "Salom A");
        sendChatMessage(CHAT_B_TG, 202, 777001L, "shared_user", "Salom B");
        assertThat(countMembers(chatAId)).isEqualTo(1);
        assertThat(countMembers(chatBId)).isEqualTo(1);

        String clientAJwt = loginAs(CLIENT_A_ID, "CLIENT_ADMIN");
        String clientBJwt = loginAs(CLIENT_B_ID, "CLIENT_ADMIN");
        String viewerAJwt = loginAs(VIEWER_A_ID, "CLIENT_VIEWER");

        // Client B creates a tenant-owned external source
        ResponseEntity<String> srcB =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100999001,\"title\":\"B Source\",\"sourceType\":\"CHANNEL\",\"monitoredChatId\":\""
                                        + chatBId
                                        + "\"}",
                                jsonBearer(clientBJwt, UUID.randomUUID().toString(), null)),
                        String.class);
        assertThat(srcB.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String srcBId = objectMapper.readTree(srcB.getBody()).path("id").asString();

        // Cross-tenant isolation: Client A attempting ANY endpoint on Chat B gets 403 Forbidden
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatBId + "/members",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatBId + "/members/777001",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        postDecision(clientAJwt, chatBId, 777001L, "{\"decision\":\"BAN\"}")
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/stats/detection?chatId=" + chatBId,
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/suspicious-members?chatId=" + chatBId,
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/external-sources?chatId=" + chatBId,
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/external-sources/" + srcBId,
                                        HttpMethod.DELETE,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        // Client A cannot access global settings or audit log
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/audit-log",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // CLIENT_VIEWER: all GETs return 200, all write calls return 403
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(viewerAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatAId + "/members",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(viewerAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/stats/detection?chatId=" + chatAId,
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(viewerAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(
                        postDecision(viewerAJwt, chatAId, 777001L, "{\"decision\":\"BAN\"}")
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatAId + "/members/777001/notes",
                                        HttpMethod.POST,
                                        new HttpEntity<>(
                                                "{\"noteText\":\"No\"}",
                                                jsonBearer(viewerAJwt, null, null)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Instant revocation: Client A's unexpired JWT works before revoke and returns 403
        // immediately after!
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatAId + "/members",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.OK);

        UUID clientARoleId =
                jdbcTemplate.queryForObject(
                        "SELECT id FROM client_chat_roles WHERE monitored_chat_id = ? AND telegram_user_id = ?",
                        UUID.class,
                        chatAId,
                        CLIENT_A_ID);
        ResponseEntity<String> revokeRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatAId + "/clients/" + clientARoleId,
                        HttpMethod.DELETE,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(revokeRes.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Exact same unexpired JWT now immediately gets 403 Forbidden!
        assertThat(
                        restTemplate
                                .exchange(
                                        "/api/v1/chats/" + chatAId + "/members",
                                        HttpMethod.GET,
                                        new HttpEntity<>(bearer(clientAJwt)),
                                        String.class)
                                .getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private UUID createActiveChatAndAssignClient(
            String ownerJwt, long tgChatId, String title, long clientUserId, String role)
            throws Exception {
        ResponseEntity<String> created =
                restTemplate.exchange(
                        "/api/v1/chats",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":"
                                        + tgChatId
                                        + ",\"chatType\":\"SUPERGROUP\",\"title\":\""
                                        + title
                                        + "\"}",
                                jsonBearer(ownerJwt, null, null)),
                        String.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID chatId =
                UUID.fromString(objectMapper.readTree(created.getBody()).path("id").asString());

        ResponseEntity<String> assigned =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/clients",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramUserId\":"
                                        + clientUserId
                                        + ",\"role\":\""
                                        + role
                                        + "\"}",
                                jsonBearer(ownerJwt, null, null)),
                        String.class);
        assertThat(assigned.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return chatId;
    }

    private String loginAs(long userId, String role) throws Exception {
        IssuedCode issued = authService.issueOneTimeCode(userId, role);
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> res =
                restTemplate.postForEntity(
                        "/api/v1/auth/token",
                        new HttpEntity<>("{\"code\":\"" + issued.code() + "\"}", h),
                        String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(res.getBody()).path("accessToken").asString();
    }

    private ResponseEntity<String> postDecision(
            String jwt, UUID chatId, long targetUserId, String body) {
        return restTemplate.exchange(
                "/api/v1/chats/" + chatId + "/members/" + targetUserId + "/decisions",
                HttpMethod.POST,
                new HttpEntity<>(body, jsonBearer(jwt, UUID.randomUUID().toString(), null)),
                String.class);
    }

    private void sendBotAdded(
            long chatId,
            String title,
            String type,
            long actorId,
            String actorUsername,
            String actorName) {
        postWebhook(
                """
                {"update_id": %d, "my_chat_member": {"date": %d,
                  "chat": {"id": %d, "type": "%s", "title": "%s"},
                  "from": {"id": %d, "is_bot": false, "first_name": "%s", "username": "%s"},
                  "old_chat_member": {"status": "left", "user": {"id": 4242, "is_bot": true}},
                  "new_chat_member": {"status": "administrator", "user": {"id": 4242, "is_bot": true}}}}
                """
                        .formatted(
                                ++nextUpdate,
                                Instant.now().getEpochSecond(),
                                chatId,
                                type,
                                title,
                                actorId,
                                actorName,
                                actorUsername));
    }

    private void sendChatMessage(
            long chatId, long msgId, long userId, String username, String text) {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d, "text": "%s",
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "User", "username": "%s"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                msgId,
                                Instant.now().getEpochSecond(),
                                text,
                                chatId,
                                userId,
                                username));
    }

    private void sendPrivateCommand(long userId, String username, String text) {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d, "text": "%s",
                  "chat": {"id": %d, "type": "private"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Client", "username": "%s"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                nextUpdate,
                                Instant.now().getEpochSecond(),
                                text,
                                userId,
                                userId,
                                username));
    }

    @Test
    void adminCanPreRegisterGroupChannelAndPrivateIdAndAutoActivateOnPromotion() {
        long preGroupTg = -1007771001L;
        long privateGroupTg = -1007771002L;
        long preChannelTg = -1007771003L;

        // Bot is NOT admin in preGroupTg yet (member only).
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChat"))
                        .withQueryParam("chat_id", equalTo("@olmos_pre"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"type\":\"supergroup\",\"id\":"
                                                        + preGroupTg
                                                        + ",\"title\":\"Olmos Pre\",\"username\":\"olmos_pre\"}}")));
        stubChatInfo(preGroupTg, "Olmos Pre", "supergroup");
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("chat_id", equalTo(String.valueOf(preGroupTg)))
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));

        // Private group returns 400 on getChat (bot not added yet).
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChat"))
                        .withQueryParam("chat_id", equalTo(String.valueOf(privateGroupTg)))
                        .willReturn(
                                aResponse()
                                        .withStatus(400)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat not found\"}")));

        // Channel not yet admin (member).
        stubChatInfo(preChannelTg, "Pop Kanal", "channel");
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("chat_id", equalTo(String.valueOf(preChannelTg)))
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));

        // 1. Admin pre-registers @olmos_pre, private chatId, and channel BEFORE bot is admin.
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d,
                  "text": "/set_group @olmos_pre",
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Owner", "username": "owner"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                nextUpdate,
                                Instant.now().getEpochSecond(),
                                ADMIN_CHAT_ID,
                                OWNER_ID));
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d,
                  "text": "/set_group %d",
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Owner", "username": "owner"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                nextUpdate,
                                Instant.now().getEpochSecond(),
                                privateGroupTg,
                                ADMIN_CHAT_ID,
                                OWNER_ID));
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d,
                  "text": "/set_group %d",
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Owner", "username": "owner"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                nextUpdate,
                                Instant.now().getEpochSecond(),
                                preChannelTg,
                                ADMIN_CHAT_ID,
                                OWNER_ID));

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                preGroupTg))
                .isEqualTo("WAITING_ADMIN");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                privateGroupTg))
                .isEqualTo("WAITING_ADMIN");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                preChannelTg))
                .isEqualTo("WAITING_ADMIN");

        // Messages before promotion are NOT tracked.
        sendChatMessage(preGroupTg, 701, 888001L, "early", "Hali kuzatilmasin");
        assertThat(countMessages(preGroupTg)).isZero();

        // 2. Non-owner group owner promotes bot to admin WITH Ban right in preGroupTg and channel.
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("chat_id", equalTo(String.valueOf(preGroupTg)))
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\",\"can_restrict_members\":true}}")));
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("chat_id", equalTo(String.valueOf(preChannelTg)))
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\",\"can_restrict_members\":true}}")));

        sendBotAdded(preGroupTg, "Olmos Pre", "supergroup", CLIENT_A_ID, "grp_owner", "Owner");
        sendBotAdded(preChannelTg, "Pop Kanal", "channel", CLIENT_B_ID, "ch_owner", "ChOwner");

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                preGroupTg))
                .isEqualTo("ACTIVE");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                preChannelTg))
                .isEqualTo("ACTIVE");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM admin_audit_log WHERE action = 'MONITORED_CHAT_AUTO_ACTIVATED'",
                                Integer.class))
                .isEqualTo(2);

        // Messages immediately tracked after auto-activation!
        sendChatMessage(preGroupTg, 702, 888002L, "after", "Endi kuzatiladi");
        assertThat(countMessages(preGroupTg)).isEqualTo(1);

        // 3. 7-day stale pending cleanup must NOT touch WAITING_ADMIN privateGroupTg.
        jdbcTemplate.update(
                "UPDATE monitored_chats SET created_at = now() - interval '10 days' WHERE telegram_chat_id = ?",
                privateGroupTg);
        int cleaned = onboardingService.cleanupStalePendingApprovals(Duration.ofDays(7));
        assertThat(cleaned).isZero();
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                privateGroupTg))
                .isEqualTo("WAITING_ADMIN");
    }

    @Test
    void pendingApprovalDoesNotSendDuplicateCardWhenBotLaterPromotedToAdmin() {
        long strangerTg = -1007772001L;
        stubChatInfo(strangerTg, "Begona Guruh", "supergroup");
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("chat_id", equalTo(String.valueOf(strangerTg)))
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"member\"}}")));

        // First: stranger adds bot as regular member -> 1 approval card.
        postWebhook(
                """
                {"update_id": %d, "my_chat_member": {"date": %d,
                  "chat": {"id": %d, "type": "supergroup", "title": "Begona Guruh"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Stranger", "username": "stranger"},
                  "old_chat_member": {"status": "left", "user": {"id": 4242, "is_bot": true}},
                  "new_chat_member": {"status": "member", "user": {"id": 4242, "is_bot": true}}}}
                """
                        .formatted(
                                ++nextUpdate,
                                Instant.now().getEpochSecond(),
                                strangerTg,
                                CLIENT_A_ID));
        drainOutbox();
        long cardsAfterMember =
                sentMessages().stream().filter(m -> m.contains("tasdiqlash kutilmoqda")).count();
        assertThat(cardsAfterMember).isEqualTo(1);

        // Second: stranger promotes bot to admin -> NO duplicate approval card!
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("chat_id", equalTo(String.valueOf(strangerTg)))
                        .withQueryParam("user_id", equalTo("4242"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"status\":\"administrator\",\"can_restrict_members\":true}}")));
        sendBotAdded(strangerTg, "Begona Guruh", "supergroup", CLIENT_A_ID, "stranger", "Stranger");
        drainOutbox();
        long cardsAfterAdmin =
                sentMessages().stream().filter(m -> m.contains("tasdiqlash kutilmoqda")).count();
        assertThat(cardsAfterAdmin).isEqualTo(1);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT bot_can_ban FROM monitored_chats WHERE telegram_chat_id = ?",
                                Boolean.class,
                                strangerTg))
                .isTrue();
    }

    @Test
    void clientRoleAssignedByUsernameIsClaimedAutomaticallyOnFirstBotStart() throws Exception {
        String ownerJwt = loginAs(OWNER_ID, "OWNER");
        UUID chatId =
                createActiveChatAndAssignClient(
                        ownerJwt, CHAT_A_TG, "Olmos Guruhi", CLIENT_A_ID, "CLIENT_ADMIN");

        // 1. OWNER assigns @Shuhrat_373 by username ONLY (no numeric telegramUserId yet).
        ResponseEntity<String> createRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/clients",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramUsername\":\"@Shuhrat_373\",\"role\":\"CLIENT_ADMIN\"}",
                                jsonBearer(ownerJwt, null, null)),
                        String.class);
        assertThat(createRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode created = objectMapper.readTree(createRes.getBody());
        String roleId = created.path("id").asString();
        assertThat(created.path("telegramUserId").isNull()).isTrue();
        assertThat(created.path("telegramUsername").asString()).isEqualTo("Shuhrat_373");

        // Login code returns 409 Conflict until @Shuhrat_373 claims their numeric ID.
        ResponseEntity<String> earlyCode =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/clients/" + roleId + "/login-code",
                        HttpMethod.POST,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(earlyCode.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2. Real @Shuhrat_373 (ID 880373) sends /start in private chat -> auto-claims!
        long realId = 880373L;
        sendPrivateCommand(realId, "Shuhrat_373", "/start");
        drainOutbox();

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT telegram_user_id FROM client_chat_roles WHERE id = ?::uuid",
                                Long.class,
                                roleId))
                .isEqualTo(realId);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM admin_audit_log WHERE action = 'CLIENT_ROLE_CLAIMED' AND target_telegram_user_id = ?",
                                Integer.class,
                                realId))
                .isEqualTo(1);
        assertThat(sentMessages())
                .anyMatch(m -> m.contains("Shuhrat_373") && m.contains(String.valueOf(realId)));

        // 3. Now login code succeeds and the client sees their assigned group!
        ResponseEntity<String> codeRes =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/clients/" + roleId + "/login-code",
                        HttpMethod.POST,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(codeRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        String clientJwt = loginAs(realId, "CLIENT_ADMIN");
        ResponseEntity<String> chatsRes =
                restTemplate.exchange(
                        "/api/v1/chats",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientJwt)),
                        String.class);
        assertThat(chatsRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(chatsRes.getBody()).contains("Olmos Guruhi");
    }

    private void stubChatInfo(long chatId, String title, String type) {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChat"))
                        .withQueryParam("chat_id", equalTo(String.valueOf(chatId)))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"type\":\""
                                                        + type
                                                        + "\",\"id\":"
                                                        + chatId
                                                        + ",\"title\":\""
                                                        + title
                                                        + "\"}}")));
    }

    private static HttpHeaders bearer(String jwt) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt);
        return h;
    }

    private static HttpHeaders jsonBearer(String jwt, String idemKey, String ifMatch) {
        HttpHeaders h = bearer(jwt);
        h.setContentType(MediaType.APPLICATION_JSON);
        if (idemKey != null) {
            h.set("Idempotency-Key", idemKey);
        }
        if (ifMatch != null) {
            h.set("If-Match", ifMatch);
        }
        return h;
    }

    private long callsTo(String method) {
        return TELEGRAM_MOCK.findAll(anyRequestedFor(anyUrl())).stream()
                .filter(r -> r.getUrl().startsWith(API + method))
                .count();
    }

    private Integer countMessages(long chatId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM group_messages WHERE chat_id = ?", Integer.class, chatId);
    }

    private Integer countMembers(UUID monitoredChatId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM members WHERE monitored_chat_id = ?",
                Integer.class,
                monitoredChatId);
    }
}
