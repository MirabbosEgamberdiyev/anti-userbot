package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * {@code Idempotency-Key} store. A key is reserved atomically before the request runs, so two
 * concurrent requests with the same key cannot both execute; the second one sees the cached
 * response (or "in progress"). Keys are scoped by principal, method and path, so one caller cannot
 * read another caller's cached response.
 */
@Repository
public class ApiIdempotencyPersistenceAdapter {

    private static final int IN_PROGRESS = 0;

    /** A reservation older than this whose request never completed may be taken over. */
    static final Duration STALE_RESERVATION = Duration.ofMinutes(2);

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ApiIdempotencyPersistenceAdapter(
            JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public Reservation reserve(
            String idempotencyKey, String method, String path, String principal) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Reservation.none();
        }
        if (idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("Idempotency-Key must be at most 128 characters");
        }
        String scopedKey = scopeKey(idempotencyKey, method, path, principal);
        Instant now = clock.instant();
        int inserted =
                jdbcTemplate.update(
                        """
                        INSERT INTO api_idempotency_keys (
                            idempotency_key, http_method, request_path, response_status,
                            response_body, created_at
                        ) VALUES (?, ?, ?, 0, '{}'::jsonb, ?)
                        ON CONFLICT (idempotency_key) DO NOTHING
                        """,
                        scopedKey,
                        method,
                        path,
                        Timestamp.from(now));
        if (inserted == 1) {
            return new Reservation(scopedKey, State.NEW, null);
        }
        Optional<CachedResponse> existing = findScoped(scopedKey);
        if (existing.isEmpty()) {
            // Released between our insert attempt and the read: let the caller retry.
            return new Reservation(scopedKey, State.IN_PROGRESS, null);
        }
        if (existing.get().status() != IN_PROGRESS) {
            return new Reservation(scopedKey, State.COMPLETED, existing.get());
        }
        int takenOver =
                jdbcTemplate.update(
                        """
                        UPDATE api_idempotency_keys SET created_at = ?
                        WHERE idempotency_key = ? AND response_status = 0 AND created_at < ?
                        """,
                        Timestamp.from(now),
                        scopedKey,
                        Timestamp.from(now.minus(STALE_RESERVATION)));
        return new Reservation(scopedKey, takenOver == 1 ? State.NEW : State.IN_PROGRESS, null);
    }

    public void complete(Reservation reservation, int status, Object body) {
        if (reservation.state() != State.NEW) {
            return;
        }
        jdbcTemplate.update(
                """
                UPDATE api_idempotency_keys
                SET response_status = ?, response_body = ?::jsonb
                WHERE idempotency_key = ? AND response_status = 0
                """,
                status,
                toJson(body),
                reservation.scopedKey());
    }

    /** Frees a reservation whose request failed, so the client can retry with the same key. */
    public void release(Reservation reservation) {
        if (reservation.state() != State.NEW) {
            return;
        }
        jdbcTemplate.update(
                "DELETE FROM api_idempotency_keys WHERE idempotency_key = ? AND response_status = 0",
                reservation.scopedKey());
    }

    private Optional<CachedResponse> findScoped(String scopedKey) {
        return jdbcTemplate
                .query(
                        """
                        SELECT response_status, response_body::text
                        FROM api_idempotency_keys
                        WHERE idempotency_key = ?
                        """,
                        (rs, rowNum) -> new CachedResponse(rs.getInt(1), rs.getString(2)),
                        scopedKey)
                .stream()
                .findFirst();
    }

    private static String scopeKey(String key, String method, String path, String principal) {
        return method + ":" + path + ":" + (principal != null ? principal : "-") + ":" + key;
    }

    private String toJson(Object body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency response", e);
        }
    }

    public enum State {
        /** No key sent: run the request without idempotency. */
        NONE,
        /** Key reserved by this request: run it, then complete or release. */
        NEW,
        /** Same key already completed: return the cached response. */
        COMPLETED,
        /** Same key is being processed by another request right now. */
        IN_PROGRESS
    }

    public record Reservation(String scopedKey, State state, CachedResponse cached) {
        static Reservation none() {
            return new Reservation(null, State.NONE, null);
        }
    }

    public record CachedResponse(int status, String bodyJson) {}
}
