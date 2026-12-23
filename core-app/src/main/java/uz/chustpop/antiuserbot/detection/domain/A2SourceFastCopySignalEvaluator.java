package uz.chustpop.antiuserbot.detection.domain;

import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

public final class A2SourceFastCopySignalEvaluator implements SignalEvaluator {

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        LeakSignalInput leak = context.leakInput();
        if (leak == null || !leak.a2TriggeredForSource()) {
            return Optional.empty();
        }
        String day = context.now().atZone(ZoneOffset.UTC).toLocalDate().toString();
        String sourceLabel =
                leak.sourceUsername() != null && !leak.sourceUsername().isBlank()
                        ? "@" + leak.sourceUsername()
                        : leak.sourceTitle();
        return Optional.of(
                new SignalFinding(
                        SignalCode.A2,
                        "source-fast-copy-" + leak.externalSourceId() + "-" + day,
                        leak.externalPublishedAt(),
                        leak.externalMessageLink(),
                        "%s manbasi 24 soatda %d marta tezkor nusxalashda qayd etildi"
                                .formatted(sourceLabel, leak.a2CountIn24h()),
                        Map.of(
                                "externalSourceId",
                                leak.externalSourceId().toString(),
                                "a2CountIn24h",
                                leak.a2CountIn24h())));
    }
}
