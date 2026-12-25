package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Old evidence stays on record but stops counting towards today's risk. */
class EvidenceAgingIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 68002L;

    @Test
    void leakOlderThanTheRelevanceWindowDoesNotMakeANewLeakCritical() {
        recordOldLeakToAnotherSource(31);

        leak(1810L);

        assertThat(currentRisk()).isEqualTo("HIGH");
        // Without aging the two leaks would also count as two sources (B2).
        assertThat(signals()).containsExactly("A1", "A1");
    }

    @Test
    void leakInsideTheRelevanceWindowStillCounts() {
        recordOldLeakToAnotherSource(29);

        leak(1830L);

        assertThat(currentRisk()).isEqualTo("CRITICAL");
        assertThat(signals()).containsExactly("A1", "A1", "B2");
    }

    /** Inserted directly: the evidence table refuses updates, so a row cannot be aged later. */
    private void recordOldLeakToAnotherSource(int daysAgo) {
        joinMember(1799L, LEAKER, "leaker", Instant.now().getEpochSecond() - 3600);
        jdbcTemplate.update(
                "INSERT INTO evidence (id, member_id, signal_code, occurred_at, summary, details,"
                        + " dedup_key, created_at)"
                        + " SELECT gen_random_uuid(), id, 'A1', now() - make_interval(days => ?),"
                        + " 'old leak',"
                        + " jsonb_build_object('externalSourceId', gen_random_uuid()::text),"
                        + " 'old-leak', now() - make_interval(days => ?)"
                        + " FROM members WHERE telegram_user_id = ?",
                daysAgo,
                daysAgo,
                LEAKER);
    }

    private void leak(long updateId) {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(updateId, updateId, 68003L, "Vali", AD_TWO, nowSec - 600);
        ingest(updateId, LEAKER, AD_TWO, Instant.ofEpochSecond(nowSec - 300));
    }

    private List<String> signals() {
        return jdbcTemplate.queryForList(
                "SELECT e.signal_code FROM evidence e JOIN members m ON m.id = e.member_id"
                        + " WHERE m.telegram_user_id = ? ORDER BY e.signal_code",
                String.class,
                LEAKER);
    }

    private String currentRisk() {
        return jdbcTemplate.queryForObject(
                "SELECT r.risk_level FROM risk_assessments r JOIN members m ON m.id = r.member_id"
                        + " WHERE m.telegram_user_id = ? AND r.is_current",
                String.class,
                LEAKER);
    }
}
