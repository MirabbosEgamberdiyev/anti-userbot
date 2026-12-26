package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertingService;
import uz.chustpop.antiuserbot.detection.adapter.in.scheduler.RiskReassessmentScheduler;

/** Old evidence stays on record but stops counting towards today's risk. */
class EvidenceAgingIT extends TelegramFlowTestSupport {

    private static final long LEAKER = 68002L;

    @Autowired private RiskReassessmentScheduler reassessment;
    @Autowired private AlertingService alerting;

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

    @Test
    void weakProfileSeenAgainAfterTheWindowCountsAgain() {
        joinWithoutUsername(1840L, LEAKER, Instant.now().getEpochSecond() - 3600);
        jdbcTemplate.execute("TRUNCATE evidence, risk_assessments CASCADE");
        insertEvidence("C2", "weak-profile", 31);

        // Rejoins inside a wave of new accounts, still without a username and a photo.
        long nowSec = Instant.now().getEpochSecond();
        chatMember(1841L, LEAKER, null, "member", "left", nowSec - 20);
        for (int i = 0; i < 5; i++) {
            joinMember(1850L + i, 68100L + i, "wave" + i, nowSec - 10);
        }
        joinWithoutUsername(1860L, LEAKER, nowSec - 5);

        assertThat(currentRisk()).isEqualTo("MEDIUM");
    }

    @Test
    void currentLevelFallsWhenItsEvidenceGetsOldOrIsDismissed() {
        recordOldLeakToAnotherSource(29);
        leak(1870L);
        assertThat(currentRisk()).isEqualTo("CRITICAL");
        drainOutbox();
        int sent = sentMessages().size();

        reassessment.reassess();
        assertThat(currentRisk()).isEqualTo("CRITICAL");

        jdbcTemplate.execute("TRUNCATE evidence");
        insertEvidence("A1", "old-leak", 31);
        reassessment.reassess();
        drainOutbox();

        assertThat(currentRisk()).isEqualTo("LOW");
        assertThat(sentMessages()).hasSize(sent);
    }

    @Test
    void levelLoweredByTheNightlyJobIsNotNewsForTheDigest() {
        joinMember(1880L, LEAKER, "leaker", Instant.now().getEpochSecond() - 3600);
        insertEvidence("A1", "old-leak", 31);
        insertEvidence("B1", "wave", 10);
        insertEvidence("C1", "link", 10);
        jdbcTemplate.update(
                "INSERT INTO risk_assessments (id, member_id, risk_level, risk_score, explanation,"
                        + " is_current, assessed_at, created_at, updated_at, version)"
                        + " SELECT gen_random_uuid(), id, 'HIGH', 60, 'x', true,"
                        + " now() - interval '10 days', now(), now(), 0"
                        + " FROM members WHERE telegram_user_id = ?",
                LEAKER);

        reassessment.reassess();

        assertThat(currentRisk()).isEqualTo("MEDIUM");
        assertThat(alerting.buildDigestText(Instant.now())).isEmpty();
    }

    @Test
    void adminsAreNotListedInTheDigest() {
        long configuredAdmin = 100001L;
        for (long user : new long[] {LEAKER, 1777L, configuredAdmin}) {
            joinMember(1890L + user % 10, user, "user" + user, Instant.now().getEpochSecond() - 60);
            jdbcTemplate.update(
                    "INSERT INTO evidence (id, member_id, signal_code, occurred_at, summary,"
                            + " details, dedup_key, created_at) SELECT gen_random_uuid(), id, 'B1',"
                            + " now(), 'x', '{}', 'digest', now() FROM members"
                            + " WHERE telegram_user_id = ?",
                    user);
            jdbcTemplate.update(
                    "UPDATE risk_assessments SET is_current = false WHERE member_id ="
                            + " (SELECT id FROM members WHERE telegram_user_id = ?)",
                    user);
            jdbcTemplate.update(
                    "INSERT INTO risk_assessments (id, member_id, risk_level, risk_score,"
                            + " explanation, is_current, assessed_at, created_at, updated_at,"
                            + " version) SELECT gen_random_uuid(), id, 'MEDIUM', 40, 'x', true,"
                            + " now(), now(), now(), 0 FROM members WHERE telegram_user_id = ?",
                    user);
        }
        jdbcTemplate.update(
                "UPDATE members SET membership_status = 'ADMIN' WHERE telegram_user_id = 1777");

        assertThat(alerting.buildDigestText(Instant.now()).orElseThrow())
                .contains("ID: " + LEAKER)
                .doesNotContain("ID: 1777")
                .doesNotContain("ID: " + configuredAdmin);
    }

    /** Inserted directly: the evidence table refuses updates, so a row cannot be aged later. */
    private void recordOldLeakToAnotherSource(int daysAgo) {
        joinMember(1799L, LEAKER, "leaker", Instant.now().getEpochSecond() - 3600);
        insertEvidence("A1", "old-leak", daysAgo);
    }

    private void insertEvidence(String signalCode, String dedupKey, int daysAgo) {
        jdbcTemplate.update(
                "INSERT INTO evidence (id, member_id, signal_code, occurred_at, summary, details,"
                        + " dedup_key, created_at)"
                        + " SELECT gen_random_uuid(), id, ?, now() - make_interval(days => ?),"
                        + " 'old evidence',"
                        + " jsonb_build_object('externalSourceId', gen_random_uuid()::text),"
                        + " ?, now() - make_interval(days => ?)"
                        + " FROM members WHERE telegram_user_id = ?",
                signalCode,
                daysAgo,
                dedupKey,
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
