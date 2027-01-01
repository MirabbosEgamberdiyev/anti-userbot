package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository.UpsertMemberCommand;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

/**
 * Reproducible PostgreSQL + HTTP performance benchmark measuring real p50/p95/p99 latency,
 * throughput (RPS), HTTP gzip transfer size, and PostgreSQL EXPLAIN ANALYZE execution plans across
 * 2,000 realistic members, 2,000 risk assessments, 200 alerts, and 150 ad fingerprints.
 */
class PerformanceBenchmarkIT extends TelegramFlowTestSupport {

    private static final Logger log = LoggerFactory.getLogger(PerformanceBenchmarkIT.class);
    private static final long OWNER_ID = 100001L;

    @LocalServerPort private int port;
    @Autowired private AdminAuthService authService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void measureApiLatencyThroughputAndDatabasePlansUnderRealisticDataset() throws Exception {
        UUID chatId = seedRealisticDataset(2_000, 200, 100, 150);
        String ownerJwt = loginWithRole(OWNER_ID, "OWNER");
        HttpHeaders auth = bearer(ownerJwt);

        // Warm-up JVM & HikariCP pool
        for (int i = 0; i < 5; i++) {
            restTemplate.exchange(
                    "/api/v1/chats/" + chatId + "/members?limit=25",
                    HttpMethod.GET,
                    new HttpEntity<>(auth),
                    String.class);
        }

        // 1. Static asset wire size with Accept-Encoding: gzip (raw HttpClient so bytes aren't
        // auto-decompressed)
        HttpClient rawHttp = HttpClient.newHttpClient();
        HttpResponse<byte[]> jsResp =
                rawHttp.send(
                        HttpRequest.newBuilder(
                                        URI.create("http://127.0.0.1:" + port + "/admin/app.js"))
                                .header("Accept-Encoding", "gzip")
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertThat(jsResp.statusCode()).isEqualTo(200);
        String contentEncoding = jsResp.headers().firstValue("Content-Encoding").orElse("none");
        String cacheControl = jsResp.headers().firstValue("Cache-Control").orElse("none");
        int wireBytes = jsResp.body().length;
        log.info(
                "PERF_STATIC app.js: wireBytes={} contentEncoding={} cacheControl={}",
                wireBytes,
                contentEncoding,
                cacheControl);

        // 2. Read API: GET /api/v1/chats/{chatId}/members?limit=25 (40 iterations)
        LatencyStats membersStats =
                measure(
                        40,
                        () -> {
                            ResponseEntity<String> r =
                                    restTemplate.exchange(
                                            "/api/v1/chats/" + chatId + "/members?limit=25",
                                            HttpMethod.GET,
                                            new HttpEntity<>(auth),
                                            String.class);
                            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
                        });
        log.info("PERF_API GET_MEMBERS: {}", membersStats.format());

        // 3. Read API: GET /api/v1/stats/detection (40 iterations)
        LatencyStats statsApi =
                measure(
                        40,
                        () -> {
                            ResponseEntity<String> r =
                                    restTemplate.exchange(
                                            "/api/v1/stats/detection?chatId=" + chatId,
                                            HttpMethod.GET,
                                            new HttpEntity<>(auth),
                                            String.class);
                            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
                        });
        log.info("PERF_API GET_STATS: {}", statsApi.format());

        // 4. Heavy Analytics API: GET /api/v1/stats/analytics?days=7 (25 iterations)
        LatencyStats analyticsApi =
                measure(
                        25,
                        () -> {
                            ResponseEntity<String> r =
                                    restTemplate.exchange(
                                            "/api/v1/stats/analytics?chatId=" + chatId + "&days=7",
                                            HttpMethod.GET,
                                            new HttpEntity<>(auth),
                                            String.class);
                            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
                        });
        log.info("PERF_API GET_ANALYTICS: {}", analyticsApi.format());

        // 5. Read API: GET /api/v1/system/overview (40 iterations)
        LatencyStats overviewApi =
                measure(
                        40,
                        () -> {
                            ResponseEntity<String> r =
                                    restTemplate.exchange(
                                            "/api/v1/system/overview?chatId=" + chatId,
                                            HttpMethod.GET,
                                            new HttpEntity<>(auth),
                                            String.class);
                            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
                        });
        log.info("PERF_API GET_OVERVIEW: {}", overviewApi.format());

        // 6. Write API: POST /api/v1/chats/{chatId}/members/{id}/notes (30 iterations)
        long targetUserId = 500_001L;
        LatencyStats writeApi =
                measure(
                        30,
                        () -> {
                            HttpHeaders h = bearer(ownerJwt);
                            h.setContentType(MediaType.APPLICATION_JSON);
                            ResponseEntity<String> r =
                                    restTemplate.exchange(
                                            "/api/v1/chats/"
                                                    + chatId
                                                    + "/members/"
                                                    + targetUserId
                                                    + "/notes",
                                            HttpMethod.POST,
                                            new HttpEntity<>(
                                                    Map.of("noteText", "Benchmark note"), h),
                                            String.class);
                            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED);
                        });
        log.info("PERF_API POST_NOTE: {}", writeApi.format());

        // 7. Hot Telegram write path: MemberRepository.upsertMember (80 iterations)
        Instant now = Instant.now();
        LatencyStats upsertStats =
                measure(
                        80,
                        () ->
                                memberRepository.upsertMember(
                                        new UpsertMemberCommand(
                                                chatId,
                                                targetUserId,
                                                "bench_user_1",
                                                "Bench",
                                                "User",
                                                null,
                                                true,
                                                null,
                                                MembershipStatus.MEMBER,
                                                now,
                                                true,
                                                false,
                                                true)));
        log.info("PERF_DB UPSERT_MEMBER: {}", upsertStats.format());

        // 8. EXPLAIN ANALYZE on ad_fingerprints pending check
        List<String> fpPlan =
                jdbcTemplate.queryForList(
                        """
                        EXPLAIN (ANALYZE, FORMAT TEXT)
                        SELECT id FROM ad_fingerprints
                        WHERE external_check_pending
                          AND GREATEST(created_at, content_since) <= now()
                        ORDER BY created_at
                        LIMIT 50
                        """,
                        String.class);
        log.info("PERF_PLAN AD_FINGERPRINTS: {}", String.join(" | ", fpPlan));

        // SLO assertions (target: read p95 < 200ms, write p95 < 300ms, analytics p95 < 1000ms)
        assertThat(membersStats.p95Ms()).isLessThan(200.0);
        assertThat(statsApi.p95Ms()).isLessThan(200.0);
        assertThat(overviewApi.p95Ms()).isLessThan(200.0);
        assertThat(analyticsApi.p95Ms()).isLessThan(1000.0);
        assertThat(writeApi.p95Ms()).isLessThan(300.0);
    }

    private UUID seedRealisticDataset(
            int memberCount, int alertCount, int decisionCount, int fingerprintCount) {
        UUID chatId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO monitored_chats (
                    id, telegram_chat_id, chat_type, title, username, status,
                    bot_is_admin, bot_can_ban, created_at, updated_at, version
                ) VALUES (?, -100999888777, 'SUPERGROUP', 'Perf Bench Group', 'perf_bench',
                          'ACTIVE', true, true, now(), now(), 0)
                """,
                chatId);

        // Bulk seed members + current risk assessments directly in PostgreSQL
        jdbcTemplate.update(
                """
                INSERT INTO members (
                    id, monitored_chat_id, telegram_user_id, current_username, first_name,
                    membership_status, message_count, joined_at, first_seen_at, last_seen_at,
                    created_at, updated_at, version
                )
                SELECT
                    gen_random_uuid(),
                    ?,
                    500000 + g,
                    'bench_user_' || g,
                    'User ' || g,
                    CASE WHEN g % 25 = 0 THEN 'KICKED'
                         WHEN g % 15 = 0 THEN 'LEFT'
                         WHEN g % 20 = 0 THEN 'RESTRICTED'
                         ELSE 'MEMBER' END,
                    g % 40,
                    now() - ((g % 120) || ' hours')::interval,
                    now() - interval '30 days',
                    now() - ((g * 3) || ' seconds')::interval,
                    now(), now(), 0
                FROM generate_series(1, ?) AS g
                """,
                chatId, memberCount);

        jdbcTemplate.update(
                """
                INSERT INTO risk_assessments (
                    id, monitored_chat_id, member_id, risk_level, risk_score,
                    explanation, is_current, assessed_at, created_at, updated_at, version
                )
                SELECT
                    gen_random_uuid(),
                    m.monitored_chat_id,
                    m.id,
                    CASE WHEN m.telegram_user_id % 100 = 0 THEN 'CRITICAL'
                         WHEN m.telegram_user_id % 50 = 0 THEN 'HIGH'
                         WHEN m.telegram_user_id % 25 = 0 THEN 'MEDIUM'
                         ELSE 'LOW' END,
                    CASE WHEN m.telegram_user_id % 100 = 0 THEN 95
                         WHEN m.telegram_user_id % 50 = 0 THEN 65
                         WHEN m.telegram_user_id % 25 = 0 THEN 30
                         ELSE 5 END,
                    'Bench assessment',
                    true,
                    m.last_seen_at,
                    now(), now(), 0
                FROM members m
                WHERE m.monitored_chat_id = ?
                """,
                chatId);

        jdbcTemplate.update(
                """
                INSERT INTO admin_alerts (
                    id, monitored_chat_id, member_id, alert_version, window_expires_at,
                    risk_level, risk_score, admin_chat_id, delivery_status,
                    resolution_status, rendered_text, created_at, updated_at, version
                )
                SELECT
                    gen_random_uuid(),
                    m.monitored_chat_id,
                    m.id,
                    1,
                    now() + interval '24 hours',
                    CASE WHEN row_number() OVER () % 3 = 0 THEN 'CRITICAL' ELSE 'HIGH' END,
                    80,
                    ?,
                    'SENT',
                    'OPEN',
                    'Bench alert',
                    now() - ((row_number() OVER () * 20) || ' minutes')::interval,
                    now(),
                    0
                FROM members m
                WHERE m.monitored_chat_id = ?
                LIMIT ?
                """,
                ADMIN_CHAT_ID, chatId, alertCount);

        jdbcTemplate.update(
                """
                INSERT INTO moderation_decisions (
                    id, monitored_chat_id, member_id, decision_type, decided_by_telegram_id,
                    decided_by_actor, reason, is_active_ban, decided_at, created_at
                )
                SELECT
                    gen_random_uuid(),
                    m.monitored_chat_id,
                    m.id,
                    CASE WHEN row_number() OVER () % 4 = 0 THEN 'FALSE_POSITIVE'
                         WHEN row_number() OVER () % 3 = 0 THEN 'MUTE'
                         ELSE 'BAN' END,
                    ?,
                    'owner',
                    'bench',
                    false,
                    now() - ((row_number() OVER () * 30) || ' minutes')::interval,
                    now()
                FROM members m
                WHERE m.monitored_chat_id = ?
                LIMIT ?
                """,
                OWNER_ID, chatId, decisionCount);

        // Seed group_messages + ad_fingerprints (mostly already checked, 5 pending)
        jdbcTemplate.update(
                """
                INSERT INTO group_messages (
                    id, monitored_chat_id, chat_id, message_id, member_id, telegram_user_id,
                    message_type, masked_text, sent_at, created_at, updated_at, version
                )
                SELECT
                    gen_random_uuid(),
                    m.monitored_chat_id,
                    -100999888777,
                    10000 + row_number() OVER (),
                    m.id,
                    m.telegram_user_id,
                    'PASSENGER_AD',
                    'Odam bor Pop Toshkent',
                    now() - ((row_number() OVER () * 5) || ' minutes')::interval,
                    now(), now(), 0
                FROM members m
                WHERE m.monitored_chat_id = ?
                LIMIT ?
                """,
                chatId,
                fingerprintCount);

        jdbcTemplate.update(
                """
                INSERT INTO ad_fingerprints (
                    id, monitored_chat_id, group_message_id, member_id, telegram_user_id,
                    route, ad_day, simhash, normalized_text_hash, created_at,
                    external_check_pending
                )
                SELECT
                    gen_random_uuid(),
                    gm.monitored_chat_id,
                    gm.id,
                    gm.member_id,
                    gm.telegram_user_id,
                    'POP_TOSHKENT',
                    CURRENT_DATE,
                    123456789,
                    decode('01020304', 'hex'),
                    gm.sent_at,
                    (row_number() OVER () <= 5)
                FROM group_messages gm
                WHERE gm.monitored_chat_id = ?
                """,
                chatId);

        jdbcTemplate.execute(
                "ANALYZE members, risk_assessments, admin_alerts, moderation_decisions, ad_fingerprints");
        return chatId;
    }

    private LatencyStats measure(int iterations, Runnable action) {
        double[] samplesMs = new double[iterations];
        long totalStart = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            long s = System.nanoTime();
            action.run();
            samplesMs[i] = (System.nanoTime() - s) / 1_000_000.0;
        }
        double totalSec = (System.nanoTime() - totalStart) / 1_000_000_000.0;
        Arrays.sort(samplesMs);
        double sum = 0.0;
        for (double v : samplesMs) {
            sum += v;
        }
        double avg = sum / iterations;
        double p50 = percentile(samplesMs, 0.50);
        double p95 = percentile(samplesMs, 0.95);
        double p99 = percentile(samplesMs, 0.99);
        double rps = totalSec > 0 ? iterations / totalSec : 0.0;
        return new LatencyStats(iterations, avg, p50, p95, p99, rps);
    }

    private static double percentile(double[] sorted, double p) {
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil(p * sorted.length) - 1));
        return sorted[idx];
    }

    private String loginWithRole(long userId, String role) throws Exception {
        IssuedCode issued = authService.issueOneTimeCode(userId, role);
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> resp =
                restTemplate.postForEntity(
                        "/api/v1/auth/token",
                        new HttpEntity<>(Map.of("code", issued.code()), h),
                        String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(resp.getBody()).path("accessToken").asString();
    }

    private static HttpHeaders bearer(String jwt) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt);
        return h;
    }

    private record LatencyStats(
            int n, double avgMs, double p50Ms, double p95Ms, double p99Ms, double rps) {
        String format() {
            return String.format(
                    "n=%d avg=%.2fms p50=%.2fms p95=%.2fms p99=%.2fms rps=%.1f",
                    n, avgMs, p50Ms, p95Ms, p99Ms, rps);
        }
    }
}
