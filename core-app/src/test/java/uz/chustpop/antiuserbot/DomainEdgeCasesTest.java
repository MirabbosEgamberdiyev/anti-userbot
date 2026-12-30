package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.alerting.domain.AdminAlertFormatter;
import uz.chustpop.antiuserbot.alerting.domain.AdminAlertFormatter.AlertRenderModel;
import uz.chustpop.antiuserbot.classification.domain.MessageClassifier;
import uz.chustpop.antiuserbot.classification.domain.MessageType;
import uz.chustpop.antiuserbot.classification.domain.PhoneExtractor;
import uz.chustpop.antiuserbot.classification.domain.RouteExtractor;
import uz.chustpop.antiuserbot.classification.domain.SimHash64;
import uz.chustpop.antiuserbot.classification.domain.TextNormalizer;
import uz.chustpop.antiuserbot.detection.domain.B1JoinWaveSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.B2MultiSourceLeakEvaluator;
import uz.chustpop.antiuserbot.detection.domain.C1ProfileLinkSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.C2WeakProfileSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.EvidenceItem;
import uz.chustpop.antiuserbot.detection.domain.RiskLevel;
import uz.chustpop.antiuserbot.detection.domain.SignalCode;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.LeakSignalInput;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalEvaluationContext;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent.EvidenceLine;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceNotFoundException;
import uz.chustpop.antiuserbot.moderation.domain.DecisionType;
import uz.chustpop.antiuserbot.moderation.domain.InvalidCallbackSignatureException;
import uz.chustpop.antiuserbot.moderation.domain.MemberNotFoundException;
import uz.chustpop.antiuserbot.moderation.domain.ModerationOutcome;
import uz.chustpop.antiuserbot.moderation.domain.NotAuthorizedAdminException;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;
import uz.chustpop.antiuserbot.shared.domain.DomainException;
import uz.chustpop.antiuserbot.shared.domain.PiiRedactor;
import uz.chustpop.antiuserbot.shared.domain.TelegramUserId;

class DomainEdgeCasesTest {

    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");

    @Test
    void coversSharedDomainPrimitivesAndMasking() {
        var uid = new TelegramUserId(12345L);
        assertThat(uid.value()).isEqualTo(12345L);
        assertThatThrownBy(() -> new TelegramUserId(0L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(PiiRedactor.maskPhones(null)).isNull();
        assertThat(PiiRedactor.maskPhones("  ")).isEqualTo("  ");
        assertThat(PiiRedactor.maskPhones("Tel: +998 90 123-45-67")).contains("+99890*****67");
        assertThat(PiiRedactor.maskSinglePhone(null)).isEqualTo("***");
        assertThat(PiiRedactor.maskSinglePhone("123")).isEqualTo("***");
        assertThat(PiiRedactor.maskSinglePhone("+998901234567")).isEqualTo("+99890*****67");

        assertThat(CallbackAction.fromCode('X')).isEmpty();
        assertThat(CallbackAction.fromCode('U')).contains(CallbackAction.UNBAN);
        assertThat(CallbackAction.fromCode('W')).contains(CallbackAction.WATCH);
        assertThat(CallbackAction.fromCode('F')).contains(CallbackAction.FALSE_POSITIVE);

        DomainException causeEx = new DomainException("boom", new RuntimeException("root")) {};
        assertThat(causeEx.getCause()).hasMessage("root");
    }

    @Test
    void coversClassificationEdgeCasesAndExtractorBranches() {
        assertThat(TextNormalizer.normalize(null)).isEmpty();
        assertThat(TextNormalizer.normalize("   ")).isEmpty();
        assertThat(TextNormalizer.normalize("Ғʻ’ʼ`´ЪьЭЮЯ")).isNotEmpty();

        assertThat(PhoneExtractor.extractE164(null)).isEmpty();
        assertThat(PhoneExtractor.extractE164("   ")).isEmpty();
        assertThat(PhoneExtractor.extractE164("99 123 45 67")).contains("+998991234567");
        assertThat(PhoneExtractor.extractE164("12 123 45 67")).isEmpty();
        assertThat(PhoneExtractor.stripPhonesForHashing(null)).isEmpty();

        assertThat(RouteExtractor.extractRoute(null)).isEqualTo("UNKNOWN");
        assertThat(RouteExtractor.extractRoute("chustdan")).isEqualTo("CHUST->ANY");
        assertThat(RouteExtractor.extractRoute("toshkentga")).isEqualTo("ANY->TOSHKENT");
        assertThat(RouteExtractor.extractRoute("olmosdan qo'yliqqa")).isEqualTo("CHUST->TOSHKENT");
        assertThat(RouteExtractor.extractRoute("sangdan chorsuga")).isEqualTo("POP->TOSHKENT");
        assertThat(RouteExtractor.extractRoute("pop")).isEqualTo("POP");
        assertThat(RouteExtractor.extractRoute("salom")).isEqualTo("UNKNOWN");

        assertThat(RouteExtractor.extractPassengerCount(null)).isEmpty();
        assertThat(RouteExtractor.extractPassengerCount("bitta odam")).contains(1);
        assertThat(RouteExtractor.extractPassengerCount("ikkita odam")).contains(2);
        assertThat(RouteExtractor.extractPassengerCount("uchta odam")).contains(3);
        assertThat(RouteExtractor.extractPassengerCount("to'rtta odam")).contains(4);
        assertThat(RouteExtractor.extractPassengerCount("hech kim")).isEmpty();

        assertThat(RouteExtractor.extractTimeWindow(null)).isEmpty();
        assertThat(RouteExtractor.extractTimeWindow("ertalab")).contains("ERTALAB");
        assertThat(RouteExtractor.extractTimeWindow("tushda")).contains("TUSHDA");
        assertThat(RouteExtractor.extractTimeWindow("kechqurun")).contains("KECHQURUN");
        assertThat(RouteExtractor.extractTimeWindow("ertaga")).contains("ERTAGA");
        assertThat(RouteExtractor.extractTimeWindow("bugun")).contains("BUGUN");
        assertThat(RouteExtractor.extractTimeWindow("vaqt yo'q")).isEmpty();

        assertThat(SimHash64.compute(null)).isZero();
        assertThat(SimHash64.compute("   ")).isZero();
        assertThat(SimHash64.similarity(0L, 0L)).isZero();

        MessageClassifier classifier = new MessageClassifier();
        assertThat(classifier.classify(null).messageType()).isEqualTo(MessageType.OTHER);
        assertThat(classifier.classify("1 ta odam bor, cobalt bo'lsa yaxshi").messageType())
                .isEqualTo(MessageType.PASSENGER_AVAILABLE);
        assertThat(classifier.classify("odam bor mashina bor joy bor").messageType())
                .isEqualTo(MessageType.DRIVER_OFFER);
        assertThat(classifier.classify("pochta olib ketamiz").messageType())
                .isEqualTo(MessageType.DRIVER_OFFER);
        assertThat(classifier.classify("posilka").messageType()).isEqualTo(MessageType.PARCEL);
    }

    @Test
    void coversMonitoringDetectionAlertingAndModerationDomainTypes() {
        for (String status :
                List.of(
                        "member",
                        "administrator",
                        "creator",
                        "left",
                        "kicked",
                        "restricted",
                        "other")) {
            MembershipStatus ms = MembershipStatus.fromTelegramStatus(status);
            ms.isActiveInGroup();
            ms.isGroupAdmin();
        }
        assertThat(MembershipStatus.fromTelegramStatus(null)).isEqualTo(MembershipStatus.UNKNOWN);
        assertThat(MembershipStatus.CREATOR.isGroupAdmin()).isTrue();
        assertThat(MembershipStatus.RESTRICTED.isActiveInGroup()).isTrue();

        var b1 = new B1JoinWaveSignalEvaluator();
        var b2 = new B2MultiSourceLeakEvaluator();
        var c1 = new C1ProfileLinkSignalEvaluator();
        var c2 = new C2WeakProfileSignalEvaluator();

        var joinWaveCtx =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        1L,
                        "user",
                        "First",
                        "Last",
                        "bio",
                        true,
                        NOW.minusSeconds(10),
                        true,
                        6L,
                        5,
                        72,
                        new LeakSignalInput(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                "Src",
                                null,
                                "https://t.me/c/1/2",
                                "Aziz",
                                NOW.minusSeconds(10),
                                NOW,
                                10,
                                0.9,
                                false,
                                true,
                                true,
                                3L),
                        2L,
                        NOW);
        assertThat(b1.evaluate(joinWaveCtx)).isPresent();
        assertThat(b2.evaluate(joinWaveCtx)).isPresent();
        assertThat(c1.evaluate(joinWaveCtx)).isEmpty();
        assertThat(c2.evaluate(joinWaveCtx)).isEmpty();

        var noWaveCtx =
                new SignalEvaluationContext(
                        UUID.randomUUID(),
                        2L,
                        "",
                        null,
                        null,
                        null,
                        false,
                        NOW.minusSeconds(80 * 3600L),
                        false,
                        1L,
                        5,
                        72,
                        null,
                        0L,
                        NOW);
        assertThat(b1.evaluate(noWaveCtx)).isEmpty();
        assertThat(b2.evaluate(noWaveCtx)).isEmpty();
        assertThat(c1.evaluate(noWaveCtx)).isEmpty();
        assertThat(c2.evaluate(noWaveCtx)).isEmpty();

        assertThat(RiskDecisionEngine.evaluate(List.of(), false, false).riskLevel())
                .isEqualTo(RiskLevel.LOW);
        assertThat(
                        RiskDecisionEngine.evaluate(
                                        List.of(
                                                new EvidenceItem(
                                                        SignalCode.A3, "w", NOW, null, "canary")),
                                        false,
                                        false)
                                .riskLevel())
                .isEqualTo(RiskLevel.CRITICAL);

        String formatted =
                AdminAlertFormatter.formatAlert(
                        new AlertRenderModel(
                                "CRITICAL",
                                100,
                                999L,
                                null,
                                List.of("old_name"),
                                null,
                                null,
                                null,
                                "MEMBER",
                                1L,
                                List.of(new EvidenceLine("A1", NOW, "Copied", null))));
        assertThat(formatted)
                .contains("Juda yuqori xavf")
                .contains("(yo‘q)")
                .contains("@old_name")
                .contains("(noma’lum)")
                .doesNotContain("[CRITICAL]");

        assertThat(new ExternalSourceNotFoundException(UUID.randomUUID()))
                .hasMessageContaining("not found");
        assertThat(new MemberNotFoundException("missing")).hasMessage("missing");
        assertThat(new NotAuthorizedAdminException("denied")).hasMessage("denied");
        assertThat(new InvalidCallbackSignatureException("bad sig")).hasMessage("bad sig");

        ModerationOutcome applied =
                new ModerationOutcome.Applied(UUID.randomUUID(), DecisionType.BAN, "ok");
        ModerationOutcome already = new ModerationOutcome.AlreadyBanned("dup");
        ModerationOutcome notBanned = new ModerationOutcome.NotBanned("none");
        ModerationOutcome expired = new ModerationOutcome.UnbanWindowExpired("exp");
        ModerationOutcome notActive = new ModerationOutcome.MemberNotActive("left");
        ModerationOutcome unauth = new ModerationOutcome.RejectedNotAuthorized("no");
        assertThat(List.of(applied, already, notBanned, expired, notActive, unauth)).hasSize(6);
    }
}
