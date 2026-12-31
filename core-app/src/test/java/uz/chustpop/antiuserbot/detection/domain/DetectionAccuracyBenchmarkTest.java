package uz.chustpop.antiuserbot.detection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import uz.chustpop.antiuserbot.classification.domain.AdCardParser;
import uz.chustpop.antiuserbot.classification.domain.SimHash64;
import uz.chustpop.antiuserbot.classification.domain.TextNormalizer;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.EvidenceItem;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.RiskEvaluationOutcome;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.LeakSignalInput;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalEvaluationContext;

/**
 * Quantitative detection accuracy benchmark covering all 8 real-world user/threat cohorts plus
 * adversarial obfuscation and correlated-signal deduplication. Computes exact Confusion Matrix
 * (TP/FP/TN/FN), Precision, Recall, F1-score, FPR, FNR, and evaluation latency.
 */
class DetectionAccuracyBenchmarkTest {

    private static final Logger log = LoggerFactory.getLogger(DetectionAccuracyBenchmarkTest.class);
    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

    private final List<SignalEvaluator> evaluators =
            List.of(
                    new A1LeakSignalEvaluator(),
                    new A2SourceFastCopySignalEvaluator(),
                    new A3AutomatedCopySignalEvaluator(),
                    new B1JoinWaveSignalEvaluator(),
                    new B2MultiSourceLeakEvaluator(),
                    new C1ProfileLinkSignalEvaluator(),
                    new C2WeakProfileSignalEvaluator());

    @Test
    void correlatedA1AndA3OnSameLeakEventDoNotDoubleCountScore() {
        String sharedEventKey = "leak-match-001";
        RiskEvaluationOutcome outcome =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(
                                        SignalCode.A1,
                                        sharedEventKey,
                                        NOW.minusSeconds(2),
                                        "https://t.me/ext/1",
                                        "copied"),
                                new EvidenceItem(
                                        SignalCode.A3,
                                        sharedEventKey,
                                        NOW,
                                        "https://t.me/ext/1",
                                        "fast theft")),
                        false,
                        false);

        assertThat(outcome.riskLevel()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(outcome.riskScore()).isEqualTo(100);
        // Only the highest-severity representative for shared dedupKey appears in explanation
        assertThat(outcome.explanation()).contains("[A3]").doesNotContain("[A1]");

        // Duplicate A1 with same dedupKey stays HIGH (score 60), NOT falsely escalated to CRITICAL
        RiskEvaluationOutcome dupA1 =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(
                                        SignalCode.A1,
                                        "same-leak",
                                        NOW.minusSeconds(5),
                                        "https://t.me/ext/2",
                                        "copied-1"),
                                new EvidenceItem(
                                        SignalCode.A1,
                                        "same-leak",
                                        NOW,
                                        "https://t.me/ext/2",
                                        "copied-2")),
                        false,
                        false);
        assertThat(dupA1.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(dupA1.riskScore()).isEqualTo(60);
    }

    @Test
    void c1DetectsUrlShortenersInBioWithoutCausingStandaloneFalsePositive() {
        var c1 = new C1ProfileLinkSignalEvaluator();
        var ctx =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        4001L,
                        "promo_driver",
                        "Driver",
                        null,
                        "Tezkor zakazlar: bit.ly/chust-vip-99",
                        true,
                        NOW.minusSeconds(7200),
                        false,
                        0L,
                        5,
                        72,
                        null,
                        0L,
                        NOW);
        var finding = c1.evaluate(ctx);
        assertThat(finding).isPresent();
        assertThat(finding.get().signalCode()).isEqualTo(SignalCode.C1);

        // Standalone C1 remains LOW and never alerts on its own
        RiskEvaluationOutcome outcome =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(
                                        SignalCode.C1,
                                        finding.get().dedupKey(),
                                        NOW,
                                        null,
                                        finding.get().summary())),
                        false,
                        false);
        assertThat(outcome.riskLevel()).isEqualTo(RiskLevel.LOW);
        assertThat(outcome.notifyImmediate()).isFalse();
    }

    @Test
    void eightCohortBenchmarkMeetsStrictPrecisionRecallAndLatencyTargets() {
        List<LabeledSample> dataset = buildEightCohortDataset();
        assertThat(dataset).hasSizeGreaterThanOrEqualTo(40);

        int tp = 0;
        int fp = 0;
        int tn = 0;
        int fn = 0;
        long totalNanos = 0L;
        long maxNanos = 0L;

        for (LabeledSample sample : dataset) {
            long start = System.nanoTime();
            List<EvidenceItem> items = new ArrayList<>();
            for (SignalEvaluator ev : evaluators) {
                ev.evaluate(sample.context())
                        .ifPresent(
                                f ->
                                        items.add(
                                                new EvidenceItem(
                                                        f.signalCode(),
                                                        f.dedupKey(),
                                                        f.occurredAt(),
                                                        f.externalLink(),
                                                        f.summary())));
            }
            RiskEvaluationOutcome outcome =
                    RiskDecisionEngine.evaluate(
                            items, sample.whitelisted(), sample.protectedAdmin());
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            if (elapsed > maxNanos) {
                maxNanos = elapsed;
            }

            // Flagged = MEDIUM (digest), HIGH, or CRITICAL (immediate alert)
            boolean predictedFlagged = outcome.notifyImmediate() || outcome.includeInDigest();

            if (sample.expectedFlagged() && predictedFlagged) {
                tp++;
            } else if (!sample.expectedFlagged() && predictedFlagged) {
                fp++;
            } else if (!sample.expectedFlagged() && !predictedFlagged) {
                tn++;
            } else {
                fn++;
            }
        }

        double precision = tp + fp == 0 ? 1.0 : (double) tp / (tp + fp);
        double recall = tp + fn == 0 ? 1.0 : (double) tp / (tp + fn);
        double f1 =
                (precision + recall) == 0.0
                        ? 0.0
                        : (2.0 * precision * recall) / (precision + recall);
        double fpr = fp + tn == 0 ? 0.0 : (double) fp / (fp + tn);
        double fnr = fn + tp == 0 ? 0.0 : (double) fn / (fn + tp);
        double avgMicros = (totalNanos / (double) dataset.size()) / 1_000.0;
        double maxMicros = maxNanos / 1_000.0;

        log.info(
                "DETECTION BENCHMARK (n={}): TP={} FP={} TN={} FN={} | Precision={} Recall={}"
                        + " F1={} FPR={} FNR={} | avgLatency={}us maxLatency={}us",
                dataset.size(),
                tp,
                fp,
                tn,
                fn,
                String.format("%.4f", precision),
                String.format("%.4f", recall),
                String.format("%.4f", f1),
                String.format("%.4f", fpr),
                String.format("%.4f", fnr),
                String.format("%.1f", avgMicros),
                String.format("%.1f", maxMicros));

        // Verify wrapped scraper card + obfuscated text extraction achieves high similarity too
        String originalAd = "Odam bor 2 kishi Popdan Toshkentga hozir +998 90 123 45 67";
        String wrappedCard =
                """
                🚕 Yangi taxi so'rovi
                👤 Alisher | 🔗 @alisher_uz | 🆔 777001
                📞 +998 90 123 45 67
                🧭 Yo'nalish: Pop → Toshkent
                📍 Manba: TOSHKENT POP CHUST OLMOS
                💬 Od\u200Bam bor 2 kishi Popdan Toshkentga hozir +998 90 123 45 67
                🕒 2026-12-30 10:00
                🔗 https://t.me/Toshkent_Pop_Chust_Olmos/8821
                """;
        var parsed = AdCardParser.parse(wrappedCard);
        assertThat(parsed.cardDetected()).isTrue();
        assertThat(parsed.sourceBacklinkMessageId()).isEqualTo(8821L);
        double sim =
                SimHash64.similarity(
                        SimHash64.compute(TextNormalizer.normalize(originalAd)),
                        SimHash64.compute(TextNormalizer.normalize(parsed.extractedBodyText())));
        assertThat(sim).isGreaterThanOrEqualTo(0.85);

        assertThat(precision).isGreaterThanOrEqualTo(0.95);
        assertThat(recall).isGreaterThanOrEqualTo(0.95);
        assertThat(f1).isGreaterThanOrEqualTo(0.95);
        assertThat(fpr).isLessThanOrEqualTo(0.05);
        assertThat(fnr).isLessThanOrEqualTo(0.05);
        assertThat(avgMicros).isLessThan(5_000.0);
    }

    private List<LabeledSample> buildEightCohortDataset() {
        List<LabeledSample> list = new ArrayList<>();
        long uid = 900_000L;

        // Cohort 1 (6 samples): Real leakers / scrapers (A1, A3, B2) -> MUST flag (true)
        for (int i = 0; i < 6; i++) {
            boolean fast = i % 2 == 0;
            list.add(
                    new LabeledSample(
                            "COHORT_1_REAL_LEAKER_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "scraper_" + i,
                                    "Scraper",
                                    null,
                                    null,
                                    true,
                                    NOW.minusSeconds(1800),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    new LeakSignalInput(
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            "Raqobat Taxi " + i,
                                            "raqobat_taxi_" + i,
                                            "https://t.me/raqobat_taxi_" + i + "/10" + i,
                                            "Aziz",
                                            NOW.minusSeconds(fast ? 5 : 40),
                                            NOW,
                                            fast ? 5 : 40,
                                            0.94,
                                            true,
                                            true,
                                            false,
                                            fast ? 2L : 1L,
                                            fast,
                                            false,
                                            10L),
                                    fast ? 2L : 1L,
                                    NOW),
                            false,
                            false,
                            true));
        }

        // Cohort 2 (6 samples): Normal active group users -> MUST NOT flag (false)
        for (int i = 0; i < 6; i++) {
            list.add(
                    new LabeledSample(
                            "COHORT_2_NORMAL_USER_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "driver_chust_" + i,
                                    "Bobur",
                                    "Karimov",
                                    "Chust - Toshkent halol haydovchi",
                                    true,
                                    NOW.minusSeconds(86400L * (10 + i)),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            false));
        }

        // Cohort 3 (5 samples): Legitimate business advertisers (phone/route in bio, no external
        // leak) -> MUST NOT flag (false)
        for (int i = 0; i < 5; i++) {
            list.add(
                    new LabeledSample(
                            "COHORT_3_LEGIT_BUSINESS_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "cobalt_servis_" + i,
                                    "Toshkent Pop",
                                    "Kundalik",
                                    "Har kuni ertalab soat 7:00 da chiqamiz +998901112233",
                                    true,
                                    NOW.minusSeconds(86400L * 30),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            false));
        }

        // Cohort 4 (5 samples): Legitimate repeat posters (same author re-posting own ad in
        // another group -> filtered out at ingestion before LeakSignalInput, zero cross-author
        // theft) -> MUST NOT flag (false)
        for (int i = 0; i < 5; i++) {
            list.add(
                    new LabeledSample(
                            "COHORT_4_REPEAT_POSTER_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "haydovchi_uz_" + i,
                                    "Sardor",
                                    null,
                                    "Cobalt bor, Chust-Toshkent",
                                    true,
                                    NOW.minusSeconds(86400L * 15),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            false));
        }

        // Cohort 5 (6 samples): Brand-new normal profiles (no photo, no username, joined 1h ago,
        // NOT in mass join wave) -> C2 ONLY -> LOW -> MUST NOT flag (false)
        for (int i = 0; i < 6; i++) {
            list.add(
                    new LabeledSample(
                            "COHORT_5_NEW_NORMAL_PROFILE_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    null,
                                    "Murod",
                                    null,
                                    null,
                                    false,
                                    NOW.minusSeconds(3600),
                                    false,
                                    1L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            false));
        }

        // Cohort 6 (5 samples): Multi-group active users (have bio link to own channel, normal
        // join,
        // no join wave, no leak) -> C1 ONLY -> LOW -> MUST NOT flag (false)
        for (int i = 0; i < 5; i++) {
            list.add(
                    new LabeledSample(
                            "COHORT_6_MULTI_GROUP_ACTIVE_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "ustoz_blog_" + i,
                                    "Jamshid",
                                    null,
                                    "Shaxsiy kanal: t.me/jamshid_notes",
                                    true,
                                    NOW.minusSeconds(86400L * 45),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            false));
        }

        // Cohort 7 (5 samples): Automated mass-join wave bots (B1 + C2) -> MEDIUM digest -> MUST
        // flag (true)
        for (int i = 0; i < 5; i++) {
            list.add(
                    new LabeledSample(
                            "COHORT_7_MASS_JOIN_BOT_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    null,
                                    "User" + i,
                                    null,
                                    null,
                                    false,
                                    NOW.minusSeconds(120),
                                    true,
                                    12L, // >= 5 joins in wave
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            true));
        }

        // Cohort 8 (5 samples): Adversarial obfuscated bypasses (homoglyph/shortener bio + join
        // wave, or fast automated copy) -> MUST flag (true)
        for (int i = 0; i < 5; i++) {
            boolean useShortener = i % 2 == 0;
            list.add(
                    new LabeledSample(
                            "COHORT_8_ADVERSARIAL_" + i,
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "adv_" + i,
                                    "Adv",
                                    null,
                                    useShortener
                                            ? "Zakazlar: bit.ly/vip-taksi-" + i
                                            : "Kanal: t.\u200Bm\u0435/tezkor_vip_" + i,
                                    true,
                                    NOW.minusSeconds(600),
                                    true,
                                    8L, // joined inside wave + obfuscated link -> B1 + C1 -> MEDIUM
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            true));
        }

        return list;
    }

    private record LabeledSample(
            String id,
            SignalEvaluationContext context,
            boolean whitelisted,
            boolean protectedAdmin,
            boolean expectedFlagged) {}
}
