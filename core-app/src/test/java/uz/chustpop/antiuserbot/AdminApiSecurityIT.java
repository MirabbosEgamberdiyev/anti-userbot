package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AdminApiSecurityIT {

    @Autowired private TestRestTemplate restTemplate;

    @org.springframework.boot.test.web.server.LocalServerPort private int port;

    @Autowired private JdbcTemplate jdbcTemplate;

    private static final String JWT_SECRET_B64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    @BeforeEach
    void reset() {
        jdbcTemplate.execute(
                "TRUNCATE TABLE external_sources, api_idempotency_keys, admin_audit_log CASCADE");
    }

    @Test
    void enforcesJwtRolesIdempotencyOptimisticLockingProblemDetailsAndOpenApi() throws Exception {
        String viewerJwt = mintHs256Jwt("viewer-1", List.of("VIEWER"));
        String adminJwt = mintHs256Jwt("admin-1", List.of("ADMIN"));
        String ownerJwt = mintHs256Jwt("owner-1", List.of("OWNER"));

        // Unauthenticated fails 401
        ResponseEntity<String> unauth =
                restTemplate.getForEntity("/api/v1/suspicious-members", String.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // VIEWER can read suspicious-members, forbidden from mutating or audit-log
        ResponseEntity<String> viewerRead =
                restTemplate.exchange(
                        "/api/v1/suspicious-members",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(viewerJwt)),
                        String.class);
        assertThat(viewerRead.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> viewerWrite =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100501,\"username\":\"s1\",\"title\":\"S1\",\"sourceType\":\"GROUP\"}",
                                jsonBearer(viewerJwt, null, null)),
                        String.class);
        assertThat(viewerWrite.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // ADMIN can create external-source with Idempotency-Key
        String idemKey = UUID.randomUUID().toString();
        String sourceBody =
                "{\"telegramChatId\":-100501,\"username\":\"s1\",\"title\":\"S1\",\"sourceType\":\"GROUP\"}";
        ResponseEntity<String> created1 =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(sourceBody, jsonBearer(adminJwt, idemKey, null)),
                        String.class);
        assertThat(created1.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<String> createdReplay =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(sourceBody, jsonBearer(adminJwt, idemKey, null)),
                        String.class);
        assertThat(createdReplay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdReplay.getBody()).isEqualTo(created1.getBody());

        // ADMIN cannot access OWNER-only /api/v1/audit-log
        ResponseEntity<String> adminAudit =
                restTemplate.exchange(
                        "/api/v1/audit-log",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(adminJwt)),
                        String.class);
        assertThat(adminAudit.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // OWNER can read /api/v1/audit-log
        ResponseEntity<String> ownerAudit =
                restTemplate.exchange(
                        "/api/v1/audit-log",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(ownerJwt)),
                        String.class);
        assertThat(ownerAudit.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Optimistic locking with If-Match on /api/v1/settings/detection returns 409 ProblemDetail
        ResponseEntity<String> settingsGet =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(adminJwt)),
                        String.class);
        assertThat(settingsGet.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(settingsGet.getHeaders().getETag()).isNotBlank();

        String updatePayload =
                "{\"simhashMinSimilarity\":0.85,\"matchWindowHours\":24,\"a2MaxDelaySeconds\":30,"
                        + "\"a2MinCountIn24h\":3,\"b1JoinWindowMinutes\":5,\"b1MinWaveSize\":5,\"c2RecentJoinHours\":72}";
        ResponseEntity<String> staleUpdate =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.PUT,
                        new HttpEntity<>(updatePayload, jsonBearer(adminJwt, null, "\"99999\"")),
                        String.class);
        assertThat(staleUpdate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(staleUpdate.getHeaders().getContentType().toString())
                .contains("application/problem+json");

        // OpenAPI spec endpoint available
        ResponseEntity<String> openApi = restTemplate.getForEntity("/v3/api-docs", String.class);
        assertThat(openApi.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(openApi.getBody()).contains("/api/v1/suspicious-members");

        // Invalid If-Match or enum returns 400 RFC 9457 ProblemDetail (not 500)
        ResponseEntity<String> invalidIfMatch =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.PUT,
                        new HttpEntity<>(
                                updatePayload, jsonBearer(adminJwt, null, "\"not-a-number\"")),
                        String.class);
        assertThat(invalidIfMatch.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidIfMatch.getHeaders().getContentType().toString())
                .contains("application/problem+json");

        // Internal endpoint rejects missing/invalid X-Internal-Secret
        ResponseEntity<String> unauthInternal =
                restTemplate.getForEntity("/internal/v1/external-sources/active", String.class);
        assertThat(unauthInternal.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsTokensWithoutOurIssuerExpiredOrTampered() throws Exception {
        String noIss = mintHs256Jwt("x", List.of("OWNER"), null, 3600);
        String foreignIss = mintHs256Jwt("x", List.of("OWNER"), "https://evil.example", 3600);
        String expired = mintHs256Jwt("x", List.of("OWNER"), "anti-userbot", -120);
        String valid = mintHs256Jwt("x", List.of("OWNER"), "anti-userbot", 3600);
        String tampered =
                valid.substring(0, valid.length() - 2) + (valid.endsWith("AA") ? "BB" : "AA");
        String algNone =
                Base64.getUrlEncoder()
                                .withoutPadding()
                                .encodeToString(
                                        "{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8))
                        + valid.substring(valid.indexOf('.'), valid.lastIndexOf('.') + 1);

        for (String token : List.of(noIss, foreignIss, expired, tampered, algNone)) {
            ResponseEntity<String> res =
                    restTemplate.exchange(
                            "/api/v1/audit-log",
                            HttpMethod.GET,
                            new HttpEntity<>(bearer(token)),
                            String.class);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        ResponseEntity<String> ok =
                restTemplate.exchange(
                        "/api/v1/audit-log",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(valid)),
                        String.class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void internalEndpointsCannotBeReachedWithEncodedOrParameterizedPaths() throws Exception {
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        String base = "http://localhost:" + port;
        for (String path :
                List.of(
                        "/%69nternal/v1/external-sources/active",
                        "/internal/v1/external-sources/%61ctive",
                        "/internal;x=1/v1/external-sources/active",
                        "/%2Finternal/v1/external-sources/active",
                        "/internal//v1/external-sources/active")) {
            java.net.http.HttpResponse<String> res =
                    client.send(
                            java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + path))
                                    .GET()
                                    .build(),
                            java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode()).as(path).isIn(400, 401, 404);
            assertThat(res.body()).as(path).doesNotContain("telegramChatId");
        }
        java.net.http.HttpResponse<String> withSecret =
                client.send(
                        java.net.http.HttpRequest.newBuilder(
                                        java.net.URI.create(
                                                base + "/%69nternal/v1/external-sources/active"))
                                .header("X-Internal-Secret", "test-internal-secret")
                                .GET()
                                .build(),
                        java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(withSecret.statusCode()).isEqualTo(200);
    }

    @Test
    void wrongLoginCodesAreThrottledPerClientWith429AndRetryAfter() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        // Behind the proxy the client is identified by X-Forwarded-For (trusted from loopback).
        headers.set("X-Forwarded-For", "203.0.113." + (int) (Math.random() * 200 + 1));
        for (int i = 0; i < 10; i++) {
            ResponseEntity<String> res =
                    restTemplate.exchange(
                            "/api/v1/auth/token",
                            HttpMethod.POST,
                            new HttpEntity<>("{\"code\":\"ZZZZZ-99999\"}", headers),
                            String.class);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        ResponseEntity<String> blocked =
                restTemplate.exchange(
                        "/api/v1/auth/token",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"code\":\"ZZZZZ-99999\"}", headers),
                        String.class);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(blocked.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
        assertThat(blocked.getHeaders().getContentType().toString())
                .contains("application/problem+json");

        // Another client is not affected.
        HttpHeaders other = new HttpHeaders();
        other.setContentType(MediaType.APPLICATION_JSON);
        other.set("X-Forwarded-For", "198.51.100.77");
        ResponseEntity<String> otherRes =
                restTemplate.exchange(
                        "/api/v1/auth/token",
                        HttpMethod.POST,
                        new HttpEntity<>("{\"code\":\"ZZZZZ-99999\"}", other),
                        String.class);
        assertThat(otherRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void idempotencyKeyIsScopedPerPrincipalAndConcurrentReplaysCreateOneRow() throws Exception {
        String admin1 = mintHs256Jwt("admin-1", List.of("ADMIN"));
        String admin2 = mintHs256Jwt("admin-2", List.of("ADMIN"));
        String key = UUID.randomUUID().toString();
        String body =
                "{\"telegramChatId\":-100601,\"username\":\"s6\",\"title\":\"S6\",\"sourceType\":\"GROUP\"}";

        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(8);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<ResponseEntity<String>>> futures =
                new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return restTemplate.exchange(
                                        "/api/v1/external-sources",
                                        HttpMethod.POST,
                                        new HttpEntity<>(body, jsonBearer(admin1, key, null)),
                                        String.class);
                            }));
        }
        start.countDown();
        java.util.Set<String> createdBodies = new java.util.HashSet<>();
        for (var f : futures) {
            ResponseEntity<String> res = f.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(res.getStatusCode().value()).isIn(201, 409);
            if (res.getStatusCode().value() == 201) {
                createdBodies.add(res.getBody());
            }
        }
        pool.shutdown();
        assertThat(createdBodies).hasSize(1);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM external_sources WHERE telegram_chat_id ="
                                        + " -100601",
                                Integer.class))
                .isEqualTo(1);

        // The same key from another principal is a different request, not a replay of admin-1's.
        ResponseEntity<String> otherPrincipal =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                body.replace("-100601", "-100602").replace("s6", "s7"),
                                jsonBearer(admin2, key, null)),
                        String.class);
        assertThat(otherPrincipal.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(otherPrincipal.getBody()).contains("-100602");

        // An oversized key is rejected, not stored.
        ResponseEntity<String> longKey =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(body, jsonBearer(admin1, "k".repeat(200), null)),
                        String.class);
        assertThat(longKey.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Eight concurrent requests and a replay produced exactly one audit entry per created row.
        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT actor_username FROM admin_audit_log"
                                        + " WHERE action = 'EXTERNAL_SOURCE_ADDED'"
                                        + " ORDER BY occurred_at",
                                String.class))
                .containsExactly("admin-1", "admin-2");
    }

    @Test
    void sourceAndSettingsChangesAreWrittenToTheAuditLog() throws Exception {
        String owner = mintHs256Jwt("tg:777", List.of("OWNER"));
        ResponseEntity<String> created =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100701,\"title\":\"A\",\"sourceType\":\"GROUP\"}",
                                jsonBearer(owner, null, null)),
                        String.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = created.getBody().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        ResponseEntity<String> paused =
                restTemplate.exchange(
                        "/api/v1/external-sources/" + id,
                        HttpMethod.PATCH,
                        new HttpEntity<>(
                                "{\"status\":\"PAUSED\"}",
                                jsonBearer(owner, null, created.getHeaders().getETag())),
                        String.class);
        assertThat(paused.getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Void> removed =
                restTemplate.exchange(
                        "/api/v1/external-sources/" + id,
                        HttpMethod.DELETE,
                        new HttpEntity<>(jsonBearer(owner, null, paused.getHeaders().getETag())),
                        Void.class);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<String> settings =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.GET,
                        new HttpEntity<>(bearer(owner)),
                        String.class);
        // Same values again (the DB is shared with other ITs): still a change request to audit.
        String update = settings.getBody().replaceAll(".*\"settings\":(\\{[^}]*}).*", "$1");
        ResponseEntity<String> put =
                restTemplate.exchange(
                        "/api/v1/settings/detection",
                        HttpMethod.PUT,
                        new HttpEntity<>(
                                update, jsonBearer(owner, null, settings.getHeaders().getETag())),
                        String.class);
        assertThat(put.getStatusCode()).isEqualTo(HttpStatus.OK);

        List<java.util.Map<String, Object>> rows =
                jdbcTemplate.queryForList(
                        "SELECT action, actor_telegram_id, actor_role, details::text AS details"
                                + " FROM admin_audit_log ORDER BY occurred_at");
        assertThat(rows)
                .extracting(r -> r.get("action"))
                .containsExactly(
                        "EXTERNAL_SOURCE_ADDED",
                        "EXTERNAL_SOURCE_STATUS_CHANGED",
                        "EXTERNAL_SOURCE_REMOVED",
                        "SETTINGS_UPDATED");
        assertThat(rows).allSatisfy(r -> assertThat(r.get("actor_role")).isEqualTo("OWNER"));
        assertThat(rows.get(0).get("details").toString()).contains("-100701").contains(id);
        assertThat(rows.get(1).get("details").toString()).contains("PAUSED");
        assertThat(rows.get(3).get("details").toString())
                .contains("\"before\"")
                .contains("\"after\"")
                .contains("simhashMinSimilarity");
    }

    @Test
    void rejectsNonNegativeChatIdAndInvalidExternalSourceEnumsWith400ProblemDetail()
            throws Exception {
        String admin = mintHs256Jwt("tg:100002", List.of("ADMIN"));

        // Positive and zero telegramChatId must be rejected by @Negative validation
        for (String invalidChatId : List.of("123456", "0")) {
            ResponseEntity<String> res =
                    restTemplate.exchange(
                            "/api/v1/external-sources",
                            HttpMethod.POST,
                            new HttpEntity<>(
                                    "{\"telegramChatId\":"
                                            + invalidChatId
                                            + ",\"title\":\"Bad\",\"sourceType\":\"GROUP\"}",
                                    jsonBearer(admin, UUID.randomUUID().toString(), null)),
                            String.class);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(res.getHeaders().getContentType().toString())
                    .contains("application/problem+json");
            assertThat(res.getBody()).contains("telegramChatId");
        }

        // Invalid sourceType enum must return 400 RFC 9457 ProblemDetail without leaking enum class
        ResponseEntity<String> badType =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100999,\"title\":\"Bad\",\"sourceType\":\"INVALID_TYPE\"}",
                                jsonBearer(admin, UUID.randomUUID().toString(), null)),
                        String.class);
        assertThat(badType.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badType.getHeaders().getContentType().toString())
                .contains("application/problem+json");
        assertThat(badType.getBody()).doesNotContain("ExternalSourceType");

        // Create valid source, then attempt PATCH with invalid status enum
        ResponseEntity<String> created =
                restTemplate.exchange(
                        "/api/v1/external-sources",
                        HttpMethod.POST,
                        new HttpEntity<>(
                                "{\"telegramChatId\":-100998,\"title\":\"Good\",\"sourceType\":\"group\"}",
                                jsonBearer(admin, UUID.randomUUID().toString(), null)),
                        String.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = created.getBody().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        ResponseEntity<String> badStatus =
                restTemplate.exchange(
                        "/api/v1/external-sources/" + id,
                        HttpMethod.PATCH,
                        new HttpEntity<>(
                                "{\"status\":\"NOT_A_STATUS\"}",
                                jsonBearer(admin, null, created.getHeaders().getETag())),
                        String.class);
        assertThat(badStatus.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badStatus.getHeaders().getContentType().toString())
                .contains("application/problem+json");
        assertThat(badStatus.getBody()).doesNotContain("ExternalSourceStatus");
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

    private static String mintHs256Jwt(String subject, List<String> roles) throws Exception {
        return mintHs256Jwt(subject, roles, "anti-userbot", 3600);
    }

    private static String mintHs256Jwt(
            String subject, List<String> roles, String issuer, long ttlSeconds) throws Exception {
        long now = Instant.now().getEpochSecond();
        String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
        String rolesJson =
                roles.stream()
                        .map(r -> "\"" + r + "\"")
                        .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        String issClaim = issuer == null ? "" : "\"iss\":\"" + issuer + "\",";
        String payloadJson =
                "{%s\"sub\":\"%s\",\"roles\":%s,\"iat\":%d,\"exp\":%d}"
                        .formatted(issClaim, subject, rolesJson, now - 60, now + ttlSeconds);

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
