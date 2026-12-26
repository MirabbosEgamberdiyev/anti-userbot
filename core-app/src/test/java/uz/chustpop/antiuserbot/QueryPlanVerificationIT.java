package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Real query plans of the hot-path repository SQL on a database with 100k+ rows per big table
 * (planner statistics refreshed with ANALYZE, sequential scans NOT disabled): every query must be
 * served by an index, never by a Seq Scan of a large table.
 */
@SpringBootTest
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class QueryPlanVerificationIT {

    private static final int ROWS = 120_000;
    private static final long MONITORED_GROUP_ID = -1001234567890L;
    private static final Pattern EXECUTION_TIME = Pattern.compile("Execution Time: ([0-9.]+) ms");
    private static final List<String> BIG_TABLES =
            List.of(
                    "members",
                    "group_messages",
                    "ad_fingerprints",
                    "external_messages",
                    "leak_matches",
                    "evidence",
                    "risk_assessments",
                    "outbox_tasks",
                    "processed_updates",
                    "admin_alerts");

    @Autowired private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        truncateAll();
    }

    @Test
    void hotPathQueriesUseIndexesAt100kRows() {
        truncateAll();
        seed();
        for (String table : BIG_TABLES) {
            jdbcTemplate.execute("ANALYZE " + table);
            Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
            assertThat(count).as("rows in %s", table).isGreaterThanOrEqualTo(100_000L);
        }

        Timestamp now = Timestamp.from(Instant.now());
        Timestamp dayAgo = Timestamp.from(Instant.now().minus(24, ChronoUnit.HOURS));
        byte[] phone =
                jdbcTemplate.queryForObject(
                        "SELECT phone_hmac FROM ad_fingerprints WHERE phone_hmac IS NOT NULL LIMIT 1",
                        byte[].class);
        byte[] textHash =
                jdbcTemplate.queryForObject(
                        "SELECT normalized_text_hash FROM ad_fingerprints LIMIT 1", byte[].class);
        UUID memberId =
                jdbcTemplate.queryForObject(
                        "SELECT member_id FROM risk_assessments ORDER BY assessed_at DESC LIMIT 1 OFFSET 500",
                        UUID.class);
        Timestamp cursorTs =
                jdbcTemplate.queryForObject(
                        "SELECT assessed_at FROM risk_assessments WHERE member_id = ? AND is_current",
                        Timestamp.class,
                        memberId);
        UUID sourceId =
                jdbcTemplate.queryForObject("SELECT id FROM external_sources LIMIT 1", UUID.class);

        // Leak matching: candidate ads of the last 24h (AdFingerprintPersistenceAdapter).
        assertIndexed(
                "fingerprint candidates",
                """
                SELECT c.* FROM (
                    SELECT f.*, gm.sent_at AS text_since
                    FROM ad_fingerprints f
                    JOIN group_messages gm ON gm.id = f.group_message_id
                    WHERE f.content_since IS NULL AND gm.chat_id IN (?, ?)
                      AND gm.sent_at >= ? AND gm.sent_at <= ?
                      AND f.created_at >= ?
                    UNION ALL
                    SELECT f.*, f.content_since AS text_since
                    FROM ad_fingerprints f
                    JOIN group_messages gm ON gm.id = f.group_message_id
                    WHERE gm.chat_id IN (?, ?)
                      AND f.content_since >= ? AND f.content_since <= ?
                ) c
                WHERE ((CAST(? AS bytea) IS NOT NULL AND c.phone_hmac = CAST(? AS bytea))
                       OR c.normalized_text_hash = ?
                       OR bit_count(CAST((c.simhash # ?) AS bit(64))) <= ?)
                ORDER BY (CAST(? AS bytea) IS NOT NULL AND c.phone_hmac = CAST(? AS bytea)) DESC,
                         (c.normalized_text_hash = ?) DESC,
                         c.text_since DESC
                LIMIT 300
                """,
                MONITORED_GROUP_ID,
                0L,
                dayAgo,
                now,
                Timestamp.from(dayAgo.toInstant().minus(1, ChronoUnit.HOURS)),
                MONITORED_GROUP_ID,
                0L,
                dayAgo,
                now,
                phone,
                phone,
                textHash,
                123456789L,
                9,
                phone,
                phone,
                textHash);

        assertIndexed(
                "member by telegram id",
                "SELECT id, membership_status FROM members WHERE telegram_user_id = ?",
                5_000_123L);

        assertIndexed(
                "update dedup", "SELECT 1 FROM processed_updates WHERE update_id = ?", 77_777L);

        assertIndexed(
                "group message dedup",
                "SELECT id FROM group_messages WHERE chat_id = ? AND message_id = ?",
                MONITORED_GROUP_ID,
                4_242L);

        assertIndexed(
                "external message dedup",
                "SELECT id FROM external_messages WHERE source_chat_id = ? AND message_id = ?",
                -100777888999L,
                4_242L);

        assertIndexed(
                "outbox claim (SKIP LOCKED)",
                """
                SELECT id FROM outbox_tasks
                WHERE (status = 'PENDING' AND available_at <= ?)
                   OR (status = 'PROCESSING' AND updated_at < ?)
                ORDER BY created_at
                LIMIT 20
                FOR UPDATE SKIP LOCKED
                """,
                now,
                dayAgo);

        assertIndexed(
                "A2 fast copies per source",
                """
                SELECT count(*) FROM leak_matches
                WHERE external_source_id = ? AND delay_seconds <= ? AND created_at >= ?
                """,
                sourceId,
                30L,
                dayAgo);

        assertIndexed(
                "active alert window of a member",
                """
                SELECT id FROM admin_alerts
                WHERE member_id = ? AND window_expires_at > ?
                ORDER BY window_expires_at DESC LIMIT 1
                """,
                memberId,
                now);

        assertIndexed(
                "evidence of a member",
                "SELECT * FROM evidence WHERE member_id = ? ORDER BY occurred_at DESC",
                memberId);

        String suspects =
                """
                SELECT m.id AS member_id, m.telegram_user_id, m.current_username,
                       m.first_name, m.membership_status, r.risk_level, r.risk_score,
                       r.explanation, r.assessed_at
                FROM risk_assessments r
                JOIN members m ON m.id = r.member_id
                WHERE r.is_current = true
                """;
        assertIndexed(
                "suspicious members, first page",
                suspects + " ORDER BY r.assessed_at DESC, r.member_id DESC LIMIT ?",
                51);
        assertIndexed(
                "suspicious members, level filter + cursor",
                suspects
                        + " AND r.risk_level = ? AND (r.assessed_at, r.member_id) < (?, ?)"
                        + " ORDER BY r.assessed_at DESC, r.member_id DESC LIMIT ?",
                "HIGH",
                cursorTs,
                memberId,
                51);

        assertIndexed(
                "daily digest",
                """
                SELECT m.telegram_user_id, r.risk_level, r.risk_score
                FROM risk_assessments r
                JOIN members m ON m.id = r.member_id
                WHERE r.is_current = true
                  AND r.risk_level = 'MEDIUM'
                  AND r.assessed_at >= ?
                  AND EXISTS (SELECT 1 FROM evidence e
                              WHERE e.member_id = r.member_id AND e.created_at >= ?)
                  -- NOT EXISTS, not LEFT JOIN ... IS NULL: the planner misjudges the latter on a small,
                  -- rarely analysed whitelist and then scans every member.
                  AND NOT EXISTS (SELECT 1 FROM whitelist w
                                  WHERE w.member_id = r.member_id AND w.active = true)
                  AND m.membership_status NOT IN ('ADMIN', 'CREATOR')
                ORDER BY r.risk_score DESC, r.assessed_at DESC
                LIMIT 50
                """,
                dayAgo,
                dayAgo);

        assertIndexed(
                "unmatched external ads for the late check",
                """
                SELECT e.id, e.external_source_id, e.source_chat_id, e.message_id,
                       e.external_author_id, e.external_author_username, e.message_link,
                       e.message_type, e.masked_text, e.route, e.phone_hmac, e.simhash,
                       e.normalized_text_hash, e.text_tokens, e.forward_origin_user_id,
                       e.forward_origin_chat_id,
                       COALESCE(e.content_since, e.published_at) AS text_since
                FROM external_messages e
                WHERE ((e.content_since IS NULL AND e.published_at BETWEEN ? AND ?)
                       OR e.content_since BETWEEN ? AND ?)
                  AND e.message_type = 'PASSENGER_AVAILABLE'
                  -- Looked up per ad: as NOT EXISTS the planner may read all matches instead.
                  AND (SELECT lm.id FROM leak_matches lm
                       WHERE lm.external_message_id = e.id LIMIT 1) IS NULL
                UNION ALL
                SELECT e.id, e.external_source_id, e.source_chat_id, e.message_id,
                       e.external_author_id, e.external_author_username, e.message_link,
                       'PASSENGER_AVAILABLE', e.masked_text, v.route, v.phone_hmac, v.simhash,
                       v.normalized_text_hash, v.text_tokens, e.forward_origin_user_id,
                       e.forward_origin_chat_id, v.content_since
                FROM external_message_versions v
                JOIN external_messages e ON e.id = v.external_message_id
                WHERE v.content_since BETWEEN ? AND ?
                  AND (SELECT lm.id FROM leak_matches lm
                       WHERE lm.external_message_id = e.id LIMIT 1) IS NULL
                ORDER BY text_since
                LIMIT ?
                """,
                dayAgo,
                now,
                dayAgo,
                now,
                dayAgo,
                now,
                5000);

        assertIndexed(
                "own earlier external posts",
                """
                SELECT p.route, p.phone_hmac, p.simhash, p.normalized_text_hash, p.text_since
                FROM external_messages e
                CROSS JOIN LATERAL (
                    SELECT e.route, e.phone_hmac, e.simhash, e.normalized_text_hash,
                           COALESCE(e.content_since, e.published_at) AS text_since
                    WHERE e.id <> ? AND e.message_type = 'PASSENGER_AVAILABLE'
                    UNION ALL
                    SELECT v.route, v.phone_hmac, v.simhash, v.normalized_text_hash,
                           v.content_since
                    FROM external_message_versions v
                    WHERE v.external_message_id = e.id) p
                WHERE e.external_author_id = ?
                  AND p.text_since BETWEEN ? AND ?
                  AND (e.forward_origin_user_id = e.external_author_id
                       OR (e.forward_origin_user_id IS NULL AND e.forward_origin_chat_id IS NULL))
                  AND NOT EXISTS (
                      SELECT 1 FROM leak_matches lm WHERE lm.external_message_id = e.id)
                ORDER BY p.text_since
                LIMIT ?
                """,
                memberId,
                1L,
                dayAgo,
                now,
                5000);

        assertIndexed(
                "stats: alerts in range",
                "SELECT count(*) FROM admin_alerts WHERE created_at >= ? AND created_at <= ?",
                dayAgo,
                now);
    }

    private void assertIndexed(String name, String sql, Object... args) {
        List<String> plan =
                jdbcTemplate.queryForList("EXPLAIN (ANALYZE) " + sql, String.class, args);
        String text = String.join("\n", plan);
        System.out.println("=== PLAN: " + name + "\n" + text);
        for (String table : BIG_TABLES) {
            assertThat(text)
                    .as("%s must not seq-scan %s:%n%s", name, table, text)
                    .doesNotContainPattern("Seq Scan on " + table + "\\b");
        }
        Matcher m = EXECUTION_TIME.matcher(text);
        assertThat(m.find()).isTrue();
        assertThat(Double.parseDouble(m.group(1)))
                .as("%s execution time (ms)", name)
                .isLessThan(250.0);
    }

    /**
     * Rows are inserted in time order, as the application writes them (every timestamp is "now" at
     * insert), so physical order and timestamps correlate the way they do in production. Every
     * member also has an older, superseded risk assessment.
     */
    private void seed() {
        // g = 1..ROWS, oldest first; "age" of row g is (ROWS - g) * 20 s, i.e. about 28 days.
        String age = "(? - g) * interval '20 seconds'";
        jdbcTemplate.update(
                """
                INSERT INTO members (id, telegram_user_id, current_username, first_name,
                    membership_status, joined_at, first_seen_at, last_seen_at, created_at, updated_at)
                SELECT gen_random_uuid(), 5000000 + g, 'user' || g, 'Name' || g, 'MEMBER',
                       now() - %1$s, now() - %1$s, now() - %1$s, now() - %1$s, now() - %1$s
                FROM generate_series(1, ?) g ORDER BY g
                """
                        .formatted(age),
                ROWS,
                ROWS,
                ROWS,
                ROWS,
                ROWS,
                ROWS);
        jdbcTemplate.update(
                """
                INSERT INTO group_messages (id, chat_id, message_id, member_id, telegram_user_id,
                    message_type, masked_text, sent_at, created_at, updated_at)
                SELECT gen_random_uuid(), ?, g, m.id, m.telegram_user_id, 'PASSENGER_AVAILABLE',
                       'Odam bor ' || g, now() - %1$s, now() - %1$s, now() - %1$s
                FROM generate_series(1, ?) g
                JOIN members m ON m.telegram_user_id = 5000000 + g
                ORDER BY g
                """
                        .formatted(age),
                MONITORED_GROUP_ID,
                ROWS,
                ROWS,
                ROWS,
                ROWS);
        jdbcTemplate.update(
                """
                INSERT INTO ad_fingerprints (id, group_message_id, member_id, telegram_user_id,
                    route, ad_day, phone_hmac, simhash, normalized_text_hash, created_at)
                SELECT gen_random_uuid(), gm.id, gm.member_id, gm.telegram_user_id,
                       CASE WHEN gm.message_id % 2 = 0 THEN 'CHUST->TOSHKENT' ELSE 'POP->TOSHKENT' END,
                       gm.sent_at::date,
                       CASE WHEN gm.message_id % 3 = 0 THEN NULL
                            ELSE decode(md5('p' || (gm.message_id % 50000)), 'hex') END,
                       (random() * 9.2e18)::bigint, decode(md5('t' || gm.message_id), 'hex'),
                       gm.sent_at
                FROM group_messages gm ORDER BY gm.sent_at
                """);
        jdbcTemplate.update(
                """
                INSERT INTO external_sources (id, telegram_chat_id, username, title, source_type,
                    status, created_at, updated_at)
                VALUES (gen_random_uuid(), -100777888999, 'raqobat', 'Raqobat', 'GROUP', 'ACTIVE',
                    now(), now())
                """);
        jdbcTemplate.update(
                """
                INSERT INTO external_messages (id, external_source_id, source_chat_id, message_id,
                    external_author_id, message_type, masked_text, published_at, created_at)
                SELECT gen_random_uuid(), s.id, s.telegram_chat_id, g, 5000000 + g,
                       'PASSENGER_AVAILABLE', 'Odam bor', now() - %1$s, now() - %1$s
                FROM generate_series(1, ?) g CROSS JOIN external_sources s ORDER BY g
                """
                        .formatted(age),
                ROWS,
                ROWS,
                ROWS);
        jdbcTemplate.update(
                """
                INSERT INTO leak_matches (id, external_message_id, group_message_id,
                    external_source_id, original_member_id, original_telegram_user_id,
                    external_author_id, similarity_score, delay_seconds, match_reason, created_at)
                SELECT gen_random_uuid(), em.id, gm.id, em.external_source_id, gm.member_id,
                       gm.telegram_user_id, em.external_author_id, 0.9, em.message_id % 600,
                       'SIMHASH', em.created_at
                FROM external_messages em
                JOIN group_messages gm ON gm.message_id = em.message_id
                ORDER BY em.created_at
                """);
        jdbcTemplate.update(
                """
                INSERT INTO evidence (id, member_id, signal_code, occurred_at, summary, details,
                    dedup_key, created_at)
                SELECT gen_random_uuid(), m.id, 'C2', m.created_at, 'weak profile', '{}'::jsonb,
                       'c2-' || m.telegram_user_id, m.created_at
                FROM members m ORDER BY m.created_at
                """);
        // Superseded assessments first (older), then the current one of every member.
        jdbcTemplate.update(
                """
                INSERT INTO risk_assessments (id, member_id, risk_level, risk_score, explanation,
                    is_current, assessed_at, created_at, updated_at)
                SELECT gen_random_uuid(), m.id, 'LOW', 5, 'seed', false,
                       m.created_at - interval '30 days', m.created_at - interval '30 days', now()
                FROM members m ORDER BY m.created_at
                """);
        jdbcTemplate.update(
                """
                INSERT INTO risk_assessments (id, member_id, risk_level, risk_score, explanation,
                    is_current, assessed_at, created_at, updated_at)
                SELECT gen_random_uuid(), m.id,
                       (ARRAY['LOW','LOW','LOW','MEDIUM','HIGH','CRITICAL'])[1 + (m.telegram_user_id % 6)::int],
                       10, 'seed', true, m.created_at, m.created_at, m.created_at
                FROM members m ORDER BY m.created_at
                """);
        jdbcTemplate.update(
                """
                INSERT INTO admin_alerts (id, member_id, alert_window, window_expires_at,
                    risk_level, risk_score, admin_chat_id, delivery_status, resolution_status,
                    rendered_text, created_at, updated_at)
                SELECT gen_random_uuid(), m.id, 1, m.created_at + interval '1 day', 'HIGH', 80,
                       -1009876543210, 'SENT', 'OPEN', 'seed', m.created_at, m.created_at
                FROM members m ORDER BY m.created_at
                """);
        // Only 50 pending tasks, due tomorrow, so the running outbox scheduler leaves them alone.
        jdbcTemplate.update(
                """
                INSERT INTO outbox_tasks (id, task_type, aggregate_id, payload, status, attempts,
                    available_at, created_at, updated_at)
                SELECT gen_random_uuid(), 'SEND_NOTICE', gen_random_uuid(), '{}'::jsonb,
                       CASE WHEN g > ? - 50 THEN 'PENDING' ELSE 'COMPLETED' END, 1,
                       CASE WHEN g > ? - 50 THEN now() + interval '1 day' ELSE now() - %1$s END,
                       now() - %1$s, now() - %1$s
                FROM generate_series(1, ?) g ORDER BY g
                """
                        .formatted(age),
                ROWS,
                ROWS,
                ROWS,
                ROWS,
                ROWS,
                ROWS);
        jdbcTemplate.update(
                """
                INSERT INTO processed_updates (update_id, update_type, received_at)
                SELECT g, 'MESSAGE', now() - %s FROM generate_series(1, ?) g ORDER BY g
                """
                        .formatted(age),
                ROWS,
                ROWS);
    }

    private void truncateAll() {
        jdbcTemplate.execute(
                """
                TRUNCATE TABLE outbox_tasks, worker_heartbeats, admin_audit_log,
                    whitelist, moderation_decisions, admin_alerts, risk_assessments,
                    evidence, leak_matches, external_messages, external_sources,
                    ad_fingerprints, group_messages, member_username_history,
                    members, processed_updates, api_idempotency_keys CASCADE
                """);
    }
}
