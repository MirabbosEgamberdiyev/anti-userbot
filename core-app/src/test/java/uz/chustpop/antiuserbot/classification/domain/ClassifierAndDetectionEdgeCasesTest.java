package uz.chustpop.antiuserbot.classification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.detection.domain.A3AutomatedCopySignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.EvidenceItem;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.RiskEvaluationOutcome;
import uz.chustpop.antiuserbot.detection.domain.RiskLevel;
import uz.chustpop.antiuserbot.detection.domain.SignalCode;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.LeakSignalInput;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalEvaluationContext;

class ClassifierAndDetectionEdgeCasesTest {

    @Test
    void extractsObfuscatedPhonesAndCustomLexiconRoutes() {
        ClassifierLexicon extended =
                ClassifierLexicon.defaults()
                        .mergedWith(
                                new ClassifierLexicon(
                                        Map.of("NAMANGAN", List.of("namangan", "chorsu_nam")),
                                        List.of("srochno odam"),
                                        List.of(),
                                        List.of()));
        MessageClassifier classifier = new MessageClassifier(extended);

        ExtractedAdDetails cyrillicPassenger =
                classifier.classify("Намангандан Тошкентга 2 та одам бор, тез: 9️⃣0️⃣ 123.45.67");
        assertThat(cyrillicPassenger.messageType()).isEqualTo(MessageType.PASSENGER_AVAILABLE);
        assertThat(cyrillicPassenger.route()).isEqualTo("NAMANGAN->TOSHKENT");
        assertThat(cyrillicPassenger.normalizedPhone()).contains("+998901234567");
        assertThat(cyrillicPassenger.passengerCount()).contains(2);

        ExtractedAdDetails customKeyword =
                classifier.classify("Srochno odam Namanganga +998 91 555 44 33");
        assertThat(customKeyword.messageType()).isEqualTo(MessageType.PASSENGER_AVAILABLE);
        assertThat(customKeyword.normalizedPhone()).contains("+998915554433");
    }

    @Test
    void a3SignalTriggersOnlyWithinMaxDelayAndMakesRiskCritical() {
        A3AutomatedCopySignalEvaluator evaluator = new A3AutomatedCopySignalEvaluator();
        Instant now = Instant.parse("2026-12-21T10:00:00Z");

        LeakSignalInput fastCopy =
                new LeakSignalInput(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "Leak Channel",
                        "leak_ch",
                        "https://t.me/leak_ch/10",
                        "Passenger",
                        now.minusSeconds(4),
                        now,
                        4,
                        1.0,
                        true,
                        true,
                        false,
                        1,
                        true,
                        false,
                        10);
        SignalEvaluationContext ctxFast =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        555L,
                        "bot_user",
                        "Bot",
                        null,
                        null,
                        false,
                        now.minusSeconds(3600),
                        false,
                        0,
                        5,
                        72,
                        fastCopy,
                        1,
                        now);
        assertThat(evaluator.evaluate(ctxFast)).isPresent();

        LeakSignalInput slowCopy =
                new LeakSignalInput(
                        fastCopy.leakMatchId(),
                        fastCopy.externalSourceId(),
                        fastCopy.sourceTitle(),
                        fastCopy.sourceUsername(),
                        fastCopy.externalMessageLink(),
                        fastCopy.originalAuthorName(),
                        now.minusSeconds(25),
                        now,
                        25,
                        1.0,
                        true,
                        true,
                        false,
                        1,
                        true,
                        false,
                        10);
        SignalEvaluationContext ctxSlow =
                new SignalEvaluationContext(
                        ctxFast.memberId(),
                        555L,
                        "bot_user",
                        "Bot",
                        null,
                        null,
                        false,
                        now.minusSeconds(3600),
                        false,
                        0,
                        5,
                        72,
                        slowCopy,
                        1,
                        now);
        assertThat(evaluator.evaluate(ctxSlow)).isEmpty();

        RiskEvaluationOutcome criticalA3 =
                RiskDecisionEngine.evaluate(
                        List.of(
                                new EvidenceItem(
                                        SignalCode.A3, "k1", now, "https://t.me/c/1", "A3 copy")),
                        true,
                        false);
        assertThat(criticalA3.riskLevel()).isEqualTo(RiskLevel.CRITICAL);
        assertThat(criticalA3.notifyImmediate()).isTrue();
    }
}
