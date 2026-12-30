package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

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
import uz.chustpop.antiuserbot.admin.application.usecase.AntiScraperService;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupBotAddedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMessageWatchlistEvent;

class AntiScraperDefenseIT extends TelegramFlowTestSupport {

    private static final long OWNER_ID = 100001L;
    private static final long CLIENT_A_ID = 770001L;

    @Autowired private AdminAuthService authService;
    @Autowired private AntiScraperService antiScraperService;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void canaryTrapEncryptedTriggeredAndCorrelated() throws Exception {
        UUID chatId = ensureActiveChat(-1007701001L, "Test Guruh A", "test_guruh_a");
        seedSilentJoiner(chatId, 880001L, "silent_spy", Instant.now().minus(Duration.ofHours(2)));
        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");

        HttpHeaders headers = bearer(ownerJwt);
        ResponseEntity<String> createdResp =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/anti-scraper/canaries",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                Map.of(
                                        "messageText",
                                        "Chustdan Toshkentga bugun 2 ta odam bor",
                                        "phoneNumber",
                                        "+998901112233"),
                                headers),
                        String.class);
        assertThat(createdResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode created = objectMapper.readTree(createdResp.getBody());
        String canaryCode = created.get("canaryCode").asString();
        assertThat(canaryCode).startsWith("PB");

        // Stored DB row never keeps plaintext phone number.
        String storedText =
                jdbcTemplate.queryForObject(
                        "SELECT message_text FROM canary_traps WHERE canary_code = ?",
                        String.class,
                        canaryCode);
        assertThat(storedText).doesNotContain("1112233");

        String stolenCard =
                """
                🚕 Yangi taxi so'rovi
                📞 —
                📍 Manba: Test Guruh A
                💬 Chustdan Toshkentga bugun 2 ta odam bor #%s
                """
                        .formatted(canaryCode);

        ResponseEntity<String> inspectResp =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/anti-scraper/inspect",
                        HttpMethod.POST,
                        new HttpEntity<>(Map.of("text", stolenCard), headers),
                        String.class);
        assertThat(inspectResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode inspect = objectMapper.readTree(inspectResp.getBody());
        assertThat(inspect.get("matched").asBoolean()).isTrue();
        assertThat(inspect.get("matchReason").asString()).isEqualTo("CANARY_TRAP");
        assertThat(inspect.get("silentJoinersAtLeak").size()).isGreaterThanOrEqualTo(1);

        String dbStatus =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM canary_traps WHERE canary_code = ?",
                        String.class,
                        canaryCode);
        assertThat(dbStatus).isEqualTo("TRIGGERED");

        Integer auditCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'CANARY_TRAP_TRIGGERED'",
                        Integer.class);
        assertThat(auditCount).isGreaterThanOrEqualTo(1);
    }

    @Test
    void wrappedCardBacklinkMatchesOriginalGroupMessageDeterministically() throws Exception {
        UUID chatId = ensureActiveChat(-1007701002L, "Test Guruh B", "test_guruh_b");
        UUID memberId = UUID.randomUUID();
        Instant sentAt = Instant.now().minus(Duration.ofSeconds(45));
        jdbcTemplate.update(
                """
                INSERT INTO members (id, monitored_chat_id, telegram_user_id, current_username,
                    first_name, has_profile_photo, joined_at, membership_status,
                    first_seen_at, last_seen_at, created_at, updated_at, version)
                VALUES (?, ?, 880010, 'ali_pass', 'Ali', true, ?, 'MEMBER', ?, ?, ?, ?, 0)
                """,
                memberId,
                chatId,
                Timestamp.from(sentAt.minus(Duration.ofDays(10))),
                Timestamp.from(sentAt),
                Timestamp.from(sentAt),
                Timestamp.from(sentAt),
                Timestamp.from(sentAt));
        jdbcTemplate.update(
                """
                INSERT INTO group_messages (id, monitored_chat_id, chat_id, message_id, member_id,
                    telegram_user_id, message_type, masked_text, sent_at, created_at, updated_at, version)
                VALUES (?, ?, -1007701002, 555001, ?, 880010, 'PASSENGER_AVAILABLE',
                    'Popdan Toshkentga 1 odam', ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                chatId,
                memberId,
                Timestamp.from(sentAt),
                Timestamp.from(sentAt),
                Timestamp.from(sentAt));

        String card =
                """
                🚕 Yangi taxi so'rovi
                📞 —
                💬 qisqartirilgan matn
                🔗 Asl xabarga o'tish (https://t.me/test_guruh_b/555001)
                """;
        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        ResponseEntity<String> resp =
                restTemplate.exchange(
                        "/api/v1/chats/" + chatId + "/anti-scraper/inspect",
                        HttpMethod.POST,
                        new HttpEntity<>(Map.of("text", card), bearer(ownerJwt)),
                        String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode json = objectMapper.readTree(resp.getBody());
        assertThat(json.get("matched").asBoolean()).isTrue();
        assertThat(json.get("matchReason").asString()).isEqualTo("BACKLINK_MSG_ID");
        assertThat(json.get("originalTelegramMessageId").asLong()).isEqualTo(555001L);
    }

    @Test
    void crossGroupSilentSuspectsRestrictedToOwnerOnly() throws Exception {
        UUID chat1 = ensureActiveChat(-1007701003L, "Guruh 1", "guruh_bir_test");
        UUID chat2 = ensureActiveChat(-1007701004L, "Guruh 2", "guruh_ikki_test");
        seedSilentJoiner(chat1, 991122L, "shared_lurker", Instant.now().minus(Duration.ofHours(5)));
        seedSilentJoiner(chat2, 991122L, "shared_lurker", Instant.now().minus(Duration.ofHours(3)));

        // Assign CLIENT_A to chat1 only
        jdbcTemplate.update(
                """
                INSERT INTO client_chat_roles (id, monitored_chat_id, telegram_user_id,
                    telegram_username, display_name, role, status, granted_by_telegram_id,
                    created_at, updated_at, version)
                VALUES (?, ?, ?, 'client_a', 'Client A', 'CLIENT_ADMIN', 'ACTIVE', ?, now(), now(), 0)
                """,
                UUID.randomUUID(),
                chat1,
                CLIENT_A_ID,
                OWNER_ID);

        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        String clientJwt = loginWithRole(CLIENT_A_ID, "CLIENT_ADMIN");

        ResponseEntity<String> ownerResp =
                restTemplate.exchange(
                        "/api/v1/owner/cross-group-suspects?chatIds=" + chat1 + "," + chat2,
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(ownerResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode json = objectMapper.readTree(ownerResp.getBody());
        assertThat(json.get("items").toString()).contains("991122");

        ResponseEntity<String> clientResp =
                restTemplate.exchange(
                        "/api/v1/owner/cross-group-suspects?chatIds=" + chat1 + "," + chat2,
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(clientJwt)),
                        String.class);
        assertThat(clientResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void watchlistAlertsWhenCompetitorBotAddedOrPromoted() {
        UUID chatId = ensureActiveChat(-1007701005L, "Himoya Test", "himoya_test_grp");
        // TelegramFlowTestSupport truncates monitored_chats CASCADE before each test,
        // so seed the watchlist rules cleanly through the real service API.
        antiScraperService.addWatchlistPattern(
                null, "BOT_USERNAME", "tezkor_taxibot", "Tezda yuramiz", "HIGH", OWNER_ID, "OWNER");
        antiScraperService.addWatchlistPattern(
                chatId,
                "BOT_USERNAME",
                "grouphelptaxsibot",
                "TEZ TOP (VIP zakaz boti)",
                "HIGH",
                OWNER_ID,
                "OWNER");
        antiScraperService.handleGroupBotAdded(
                new GroupBotAddedEvent(
                        -1007701005L,
                        "Himoya Test",
                        12345L,
                        "some_adder",
                        "Adder",
                        99999L,
                        "tezkor_taxibot",
                        "Tezda yuramiz",
                        Instant.now()));
        antiScraperService.handleGroupMessageWatchlist(
                new GroupMessageWatchlistEvent(
                        -1007701005L,
                        "Himoya Test",
                        777L,
                        54321L,
                        "spammer",
                        "Spammer",
                        "Bepul zakaz olish uchun @GroupHelpTaxsiBot ga kiring",
                        Instant.now()));
        drainOutbox();

        assertThat(sentMessages())
                .anySatisfy(m -> assertThat(m).contains("tezkor_taxibot"))
                .anySatisfy(m -> assertThat(m).contains("TEZ TOP"));
    }

    @Test
    void leakEventCorrelatesOnlyIntoMatchingTenantChat() {
        UUID chatA = ensureActiveChat(-1007701010L, "Tenant A", "tenant_a_corr");
        UUID chatB = ensureActiveChat(-1007701011L, "Tenant B", "tenant_b_corr");
        Instant now = Instant.now();
        seedSilentJoiner(chatA, 881001L, "joiner_a", now.minus(Duration.ofHours(2)));
        seedSilentJoiner(chatB, 881002L, "joiner_b", now.minus(Duration.ofHours(2)));

        UUID authorB = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO members (id, monitored_chat_id, telegram_user_id, current_username,
                    first_name, has_profile_photo, joined_at, membership_status,
                    first_seen_at, last_seen_at, created_at, updated_at, version)
                VALUES (?, ?, 881099, 'author_b', 'Author B', true, ?, 'MEMBER', ?, ?, ?, ?, 0)
                """,
                authorB,
                chatB,
                Timestamp.from(now.minus(Duration.ofDays(30))),
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
        UUID msgB = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO group_messages (id, monitored_chat_id, chat_id, message_id, member_id,
                    telegram_user_id, message_type, masked_text, sent_at, created_at, updated_at, version)
                VALUES (?, ?, -1007701011, 777002, ?, 881099, 'PASSENGER_AVAILABLE',
                    'Popdan Toshkentga', ?, ?, ?, 0)
                """,
                msgB,
                chatB,
                authorB,
                Timestamp.from(now.minus(Duration.ofMinutes(1))),
                Timestamp.from(now),
                Timestamp.from(now));

        antiScraperService.correlateFromLeakEvent(
                new uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "Rival Source",
                        "rival_src",
                        UUID.randomUUID(),
                        "https://t.me/rival_src/10",
                        999L,
                        "thief",
                        null,
                        false,
                        authorB,
                        881099L,
                        "Author B",
                        now.minus(Duration.ofMinutes(1)),
                        now,
                        60L,
                        1.0,
                        true,
                        true,
                        false,
                        1L,
                        true,
                        false,
                        msgB));

        Integer corrA =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM leak_suspect_correlations WHERE monitored_chat_id = ?",
                        Integer.class,
                        chatA);
        Integer corrB =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM leak_suspect_correlations WHERE monitored_chat_id = ?",
                        Integer.class,
                        chatB);
        assertThat(corrA).isZero();
        assertThat(corrB).isEqualTo(1);
    }

    private UUID ensureActiveChat(long tgChatId, String title, String username) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO monitored_chats (id, telegram_chat_id, chat_type, title, username,
                    status, alert_chat_id, bot_is_admin, bot_can_ban, created_at, updated_at, version)
                VALUES (?, ?, 'SUPERGROUP', ?, ?, 'ACTIVE', ?, true, true, now(), now(), 0)
                ON CONFLICT (telegram_chat_id) DO UPDATE SET status = 'ACTIVE', title = EXCLUDED.title, username = EXCLUDED.username
                """,
                id,
                tgChatId,
                title,
                username,
                ADMIN_CHAT_ID);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM monitored_chats WHERE telegram_chat_id = ?", UUID.class, tgChatId);
    }

    private void seedSilentJoiner(UUID chatId, long tgUserId, String username, Instant joinedAt) {
        jdbcTemplate.update(
                """
                INSERT INTO members (id, monitored_chat_id, telegram_user_id, current_username,
                    first_name, has_profile_photo, joined_at, membership_status,
                    first_seen_at, last_seen_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 'User', false, ?, 'MEMBER', ?, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                chatId,
                tgUserId,
                username,
                Timestamp.from(joinedAt),
                Timestamp.from(joinedAt),
                Timestamp.from(joinedAt),
                Timestamp.from(joinedAt),
                Timestamp.from(joinedAt));
    }

    private String loginWithRole(long telegramUserId, String role) throws Exception {
        IssuedCode issued = authService.issueOneTimeCode(telegramUserId, role);
        ResponseEntity<String> resp =
                restTemplate.postForEntity(
                        "/api/v1/auth/token", Map.of("code", issued.code()), String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(resp.getBody()).path("accessToken").asString();
    }

    private HttpHeaders bearer(String jwt) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt);
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }
}
