package uz.chustpop.antiuserbot.detection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.EvidenceItem;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.RiskEvaluationOutcome;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.LeakSignalInput;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalEvaluationContext;

class SignalAndRiskRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    @Test
    void singleA1TriggersHighAndHumanReadableSummary() {
        var evaluator = new A1LeakSignalEvaluator();
        var ctx =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        2001L,
                        "leaker",
                        "Bot",
                        null,
                        null,
                        true,
                        NOW.minusSeconds(3600),
                        false,
                        0L,
                        5,
                        72,
                        new LeakSignalInput(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                "Raqobat Taxi",
                                "raqobat_taxi",
                                "https://t.me/raqobat_taxi/42",
                                "Aziz",
                                NOW.minusSeconds(6),
                                NOW,
                                6,
                                0.95,
                                true,
                                true,
                                false,
                                1L),
                        1L,
                        NOW);

        var finding = evaluator.evaluate(ctx);
        assertThat(finding).isPresent();
        assertThat(finding.get().signalCode()).isEqualTo(SignalCode.A1);
        assertThat(finding.get().summary())
                .contains("Aziz")
                .contains("6 soniyadan keyin")
                .contains("@raqobat_taxi")
                .contains("95%")
                .contains("telefon mos");

        RiskEvaluationOutcome outcome =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(
                                        SignalCode.A1,
                                        "k1",
                                        NOW,
                                        finding.get().externalLink(),
                                        finding.get().summary())),
                        false,
                        false);
        assertThat(outcome.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(outcome.notifyImmediate()).isTrue();
    }

    @Test
    void twoA1EvidencesEscalateToCritical() {
        RiskEvaluationOutcome outcome =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(
                                        SignalCode.A1, "k1", NOW.minusSeconds(60), "link1", "s1"),
                                new EvidenceItem(SignalCode.A1, "k2", NOW, "link2", "s2")),
                        false,
                        false);
        assertThat(outcome.riskLevel()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(outcome.notifyImmediate()).isTrue();
    }

    @Test
    void pureCSignalsNeverAlertAndStayLow() {
        RiskEvaluationOutcome outcome =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(SignalCode.C1, "c1", NOW, null, "link in bio"),
                                new EvidenceItem(
                                        SignalCode.C2, "c2", NOW, null, "no photo no username")),
                        false,
                        false);
        assertThat(outcome.riskLevel()).isEqualTo(RiskLevel.LOW);
        assertThat(outcome.notifyImmediate()).isFalse();
        assertThat(outcome.includeInDigest()).isFalse();
    }

    @Test
    void b1PlusC2ProducesMediumDigestWithoutImmediateAlert() {
        RiskEvaluationOutcome outcome =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(SignalCode.B1, "b1", NOW, null, "join wave"),
                                new EvidenceItem(SignalCode.C2, "c2", NOW, null, "weak profile")),
                        false,
                        false);
        assertThat(outcome.riskLevel()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(outcome.notifyImmediate()).isFalse();
        assertThat(outcome.includeInDigest()).isTrue();
    }

    @Test
    void whitelistedOrAdminSuppressesMediumAndLowAlertsButAllowsA1() {
        RiskEvaluationOutcome mediumSuppressed =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(SignalCode.B1, "b1", NOW, null, "wave"),
                                new EvidenceItem(SignalCode.C1, "c1", NOW, null, "bio")),
                        true,
                        false);
        assertThat(mediumSuppressed.notifyImmediate()).isFalse();
        assertThat(mediumSuppressed.includeInDigest()).isFalse();

        RiskEvaluationOutcome a1StillAlerts =
                RiskDecisionEngine.evaluate(
                        List.of(new EvidenceItem(SignalCode.A1, "a1", NOW, "url", "copied")),
                        true,
                        true);
        assertThat(a1StillAlerts.riskLevel()).isEqualTo(RiskLevel.HIGH);
        assertThat(a1StillAlerts.notifyImmediate()).isTrue();
    }

    @Test
    void c1AndC2EvaluatorsDetectExpectedProfiles() {
        var c1 = new C1ProfileLinkSignalEvaluator();
        var c2 = new C2WeakProfileSignalEvaluator();
        var ctx =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        3001L,
                        null,
                        "Driver",
                        null,
                        "Toshkent Chust t.me/boshqa_taxi_bot",
                        false,
                        NOW.minusSeconds(3600),
                        true,
                        1L,
                        5,
                        72,
                        null,
                        0L,
                        NOW);

        assertThat(c1.evaluate(ctx)).isPresent();
        assertThat(c2.evaluate(ctx)).isPresent();

        // Obfuscated Cyrillic homoglyph & spaced link in bio are caught, while ordinary bio is
        // clean
        var obfuscated =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        3002L,
                        "ali_uz",
                        "Ali",
                        null,
                        "Yangi kanal t.\u200Bm\u0435/chust_elon",
                        true,
                        NOW.minusSeconds(3600),
                        false,
                        0L,
                        5,
                        72,
                        null,
                        0L,
                        NOW);
        var clean =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        3003L,
                        "dilshod_88",
                        "Dilshod",
                        null,
                        "Oddiy yo'lovchi, Chustlik",
                        true,
                        NOW.minusSeconds(3600),
                        false,
                        0L,
                        5,
                        72,
                        null,
                        0L,
                        NOW);
        assertThat(c1.evaluate(obfuscated)).isPresent();
        assertThat(c1.evaluate(clean)).isEmpty();
    }
}
