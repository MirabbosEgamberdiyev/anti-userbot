package uz.chustpop.antiuserbot.detection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import uz.chustpop.antiuserbot.classification.domain.AdCardParser;
import uz.chustpop.antiuserbot.classification.domain.SimHash64;
import uz.chustpop.antiuserbot.classification.domain.TextNormalizer;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.EvidenceItem;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.ReviewRecommendation;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.RiskEvaluationOutcome;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.LeakSignalInput;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalEvaluationContext;

/**
 * Expanded quantitative detection accuracy benchmark (n = 132 across 11 real-world cohorts)
 * covering ordinary/active/new/silent users, shared-phone legitimate drivers, independent identical
 * posters, real scrapers, forward copiers, paraphrased copiers, multi-source leakers, and
 * adversarial obfuscated mass-join waves (verifying {@link ReviewRecommendation#NEEDS_REVIEW}
 * calibration).
 */
class DetectionAccuracyBenchmarkTest {

    private static final Logger log = LoggerFactory.getLogger(DetectionAccuracyBenchmarkTest.class);
    private static final Instant NOW = Instant.parse("2027-01-01T10:00:00Z");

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
        assertThat(outcome.reviewRecommendation()).isEqualTo(ReviewRecommendation.RECOMMEND_ACTION);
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
        assertThat(outcome.reviewRecommendation()).isEqualTo(ReviewRecommendation.NONE);
    }

    @Test
    void elevenCohort132SampleBenchmarkMeetsPrecisionRecallConfidenceAndLatencyTargets() {
        List<LabeledSample> dataset = buildElevenCohortDataset();
        assertThat(dataset).hasSize(132);

        int tp = 0;
        int fp = 0;
        int tn = 0;
        int fn = 0;
        int exactRecommendationMatches = 0;
        double[] latenciesUs = new double[dataset.size()];
        Map<String, int[]> perCohort = new LinkedHashMap<>();

        for (int i = 0; i < dataset.size(); i++) {
            LabeledSample sample = dataset.get(i);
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
            latenciesUs[i] = (System.nanoTime() - start) / 1_000.0;

            boolean expectedFlagged = sample.expectedRecommendation() != ReviewRecommendation.NONE;
            boolean predictedFlagged = outcome.reviewRecommendation() != ReviewRecommendation.NONE;
            if (outcome.reviewRecommendation() == sample.expectedRecommendation()) {
                exactRecommendationMatches++;
            }

            int[] c = perCohort.computeIfAbsent(sample.cohort(), k -> new int[4]);
            if (expectedFlagged && predictedFlagged) {
                tp++;
                c[0]++;
            } else if (!expectedFlagged && predictedFlagged) {
                fp++;
                c[1]++;
            } else if (!expectedFlagged && !predictedFlagged) {
                tn++;
                c[2]++;
            } else {
                fn++;
                c[3]++;
            }
        }

        Arrays.sort(latenciesUs);
        double avgUs = Arrays.stream(latenciesUs).average().orElse(0.0);
        double p95Us = latenciesUs[(int) Math.ceil(0.95 * latenciesUs.length) - 1];
        double precision = tp + fp == 0 ? 1.0 : (double) tp / (tp + fp);
        double recall = tp + fn == 0 ? 1.0 : (double) tp / (tp + fn);
        double f1 =
                (precision + recall) == 0.0
                        ? 0.0
                        : (2.0 * precision * recall) / (precision + recall);
        double fpr = fp + tn == 0 ? 0.0 : (double) fp / (fp + tn);
        double fnr = fn + tp == 0 ? 0.0 : (double) fn / (fn + tp);

        log.info(
                "DETECTION BENCHMARK v2 (n={}, cohorts={}): TP={} FP={} TN={} FN={} |"
                        + " Precision={} Recall={} F1={} FPR={} FNR={} |"
                        + " exactRec={}/{} avgUs={} p95Us={}",
                dataset.size(),
                perCohort.size(),
                tp,
                fp,
                tn,
                fn,
                String.format("%.4f", precision),
                String.format("%.4f", recall),
                String.format("%.4f", f1),
                String.format("%.4f", fpr),
                String.format("%.4f", fnr),
                exactRecommendationMatches,
                dataset.size(),
                String.format("%.1f", avgUs),
                String.format("%.1f", p95Us));
        perCohort.forEach(
                (cohort, m) ->
                        log.info(
                                "  COHORT {}: TP={} FP={} TN={} FN={}",
                                cohort,
                                m[0],
                                m[1],
                                m[2],
                                m[3]));

        // Verify wrapped scraper card + paraphrased/obfuscated body similarity
        String originalAd = "Odam bor 2 kishi Popdan Toshkentga hozir +998 90 123 45 67";
        String wrappedCard =
                """
                🚕 Yangi taxi so'rovi
                👤 Alisher | 🔗 @alisher_uz | 🆔 777001
                📞 +998 90 123 45 67
                🧭 Yo'nalish: Pop → Toshkent
                📍 Manba: TOSHKENT POP CHUST OLMOS
                💬 Od\u200Bam bor 2 kishi Popdan Toshkentga hozir +998 90 123 45 67
                🕒 2027-01-01 10:00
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
        assertThat(exactRecommendationMatches).isEqualTo(dataset.size());
        assertThat(p95Us).isLessThan(5_000.0);
    }

    private List<LabeledSample> buildElevenCohortDataset() {
        List<LabeledSample> list = new ArrayList<>(132);
        long uid = 900_000L;

        // 1. Ordinary users (12) -> NONE
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "01_ORDINARY_USER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "oddiy_uz_" + i,
                                    "Akmal",
                                    "Sobirov",
                                    "Pop tumani",
                                    true,
                                    NOW.minusSeconds(86400L * (15 + i)),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NONE));
        }

        // 2. Active frequent users / drivers (12) -> NONE
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "02_ACTIVE_USER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "driver_pop_" + i,
                                    "Bobur",
                                    "Karimov",
                                    "Chust - Toshkent har kuni ertalab +998901234567",
                                    true,
                                    NOW.minusSeconds(86400L * (40 + i)),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NONE));
        }

        // 3. Brand-new normal profiles (C2 only, no wave/leak) (12) -> NONE
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "03_NEW_NORMAL_USER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    null,
                                    "Murod" + i,
                                    null,
                                    null,
                                    false,
                                    NOW.minusSeconds(1800L + i * 60L),
                                    false,
                                    1L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NONE));
        }

        // 4. Silent users (0 messages, ordinary join, old account) (12) -> NONE
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "04_SILENT_USER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "quiet_member_" + i,
                                    "Dilnoza",
                                    null,
                                    null,
                                    true,
                                    NOW.minusSeconds(86400L * 20),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NONE));
        }

        // 5. Real scrapers (A1 + A3 fast automated copy <= 10s) (12) -> RECOMMEND_ACTION
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "05_REAL_SCRAPER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "scraper_" + i,
                                    "Scraper",
                                    null,
                                    null,
                                    false,
                                    NOW.minusSeconds(3600),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    new LeakSignalInput(
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            "Raqobat Taxi " + i,
                                            "raqobat_taxi_" + i,
                                            "https://t.me/raqobat_taxi_" + i + "/20" + i,
                                            "Aziz",
                                            NOW.minusSeconds(5),
                                            NOW,
                                            5,
                                            0.96,
                                            true,
                                            true,
                                            true,
                                            4L,
                                            true,
                                            false,
                                            10L),
                                    1L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.RECOMMEND_ACTION));
        }

        // 6. Forward copiers (A3 forwardedOriginal=true <= 10s) (12) -> RECOMMEND_ACTION
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "06_FORWARD_COPIER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "fwd_bot_" + i,
                                    "Forwarder",
                                    null,
                                    null,
                                    true,
                                    NOW.minusSeconds(7200),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    new LeakSignalInput(
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            "Tez Top VIP",
                                            "tez_top_vip",
                                            "https://t.me/tez_top_vip/50" + i,
                                            "Rustam",
                                            NOW.minusSeconds(4),
                                            NOW,
                                            4,
                                            0.99,
                                            true,
                                            true,
                                            false,
                                            1L,
                                            false,
                                            true,
                                            10L),
                                    1L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.RECOMMEND_ACTION));
        }

        // 7. Paraphrased / edited copiers (A1 delay 35s, similarity 0.87, phone+route match) (12)
        // -> RECOMMEND_ACTION
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "07_PARAPHRASED_COPIER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "edit_copier_" + i,
                                    "DriverX",
                                    null,
                                    null,
                                    true,
                                    NOW.minusSeconds(14400),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    new LeakSignalInput(
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            "Chust Boshqa",
                                            "chust_boshqa",
                                            "https://t.me/chust_boshqa/70" + i,
                                            "Sardor",
                                            NOW.minusSeconds(35),
                                            NOW,
                                            35,
                                            0.87,
                                            true,
                                            true,
                                            false,
                                            1L,
                                            false,
                                            false,
                                            10L),
                                    1L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.RECOMMEND_ACTION));
        }

        // 8. Multi-source leakers (A1 + B2 across >= 2 external sources) (12) -> RECOMMEND_ACTION
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "08_MULTI_SOURCE_LEAKER",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "multi_leak_" + i,
                                    "Relay",
                                    null,
                                    "t.me/tezkor_taksi_vip",
                                    false,
                                    NOW.minusSeconds(3600),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    new LeakSignalInput(
                                            UUID.randomUUID(),
                                            UUID.randomUUID(),
                                            "Namangan Taxi",
                                            "namangan_taxi",
                                            "https://t.me/namangan_taxi/90" + i,
                                            "Olim",
                                            NOW.minusSeconds(25),
                                            NOW,
                                            25,
                                            0.91,
                                            true,
                                            true,
                                            true,
                                            5L,
                                            false,
                                            false,
                                            10L),
                                    3L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.RECOMMEND_ACTION));
        }

        // 9. Different legitimate users sharing a dispatch/family phone (no external leak, bio
        // contains phone) (12) -> NONE
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "09_SHARED_PHONE_LEGIT",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "dispetcher_jamoa_" + i,
                                    "Jamoa " + i,
                                    null,
                                    "Rasmiy dispetcher +998 90 555 44 33",
                                    true,
                                    NOW.minusSeconds(86400L * 60),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NONE));
        }

        // 10. Independent users posting identical common ads inside group (C1-only own channel link
        // or clean profile, no cross-group theft) (12) -> NONE
        for (int i = 0; i < 12; i++) {
            list.add(
                    new LabeledSample(
                            "10_INDEPENDENT_IDENTICAL_AD",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    "mustaqil_haydovchi_" + i,
                                    "Jasur",
                                    null,
                                    i % 2 == 0 ? "t.me/jasur_shaxsiy" : "Toshkentdan Popga 1 odam",
                                    true,
                                    NOW.minusSeconds(86400L * 25),
                                    false,
                                    0L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NONE));
        }

        // 11. Adversarial obfuscated / URL-shortener + mass-join wave (B1 + C1/C2) (12) ->
        // NEEDS_REVIEW (digest only, NOT immediate action!)
        for (int i = 0; i < 12; i++) {
            boolean shortener = i % 3 == 0;
            boolean homoglyph = i % 3 == 1;
            list.add(
                    new LabeledSample(
                            "11_ADVERSARIAL_WAVE_NEEDS_REVIEW",
                            new SignalEvaluationContext(
                                    UUID.randomUUID(),
                                    ++uid,
                                    shortener || homoglyph ? "adv_" + i : null,
                                    "Account" + i,
                                    null,
                                    shortener
                                            ? "Zakazlar: bit.ly/chust-vip-" + i
                                            : homoglyph
                                                    ? "Kanal: t.\u200Bm\u0435/tezkor_vip_" + i
                                                    : null,
                                    shortener || homoglyph,
                                    NOW.minusSeconds(300),
                                    true,
                                    10L,
                                    5,
                                    72,
                                    null,
                                    0L,
                                    NOW),
                            false,
                            false,
                            ReviewRecommendation.NEEDS_REVIEW));
        }

        return list;
    }

    private record LabeledSample(
            String cohort,
            SignalEvaluationContext context,
            boolean whitelisted,
            boolean protectedAdmin,
            ReviewRecommendation expectedRecommendation) {}
}
