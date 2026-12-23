package uz.chustpop.antiuserbot.detection.domain;

import java.util.Map;
import java.util.Optional;

public final class B2MultiSourceLeakEvaluator implements SignalEvaluator {

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        if (context.leakInput() == null || context.distinctLeakSourcesCount() < 2) {
            return Optional.empty();
        }
        return Optional.of(
                new SignalFinding(
                        SignalCode.B2,
                        // One B2 per member: evidence is append-only, so a per-count key would add
                        // a new B2 row (and score) for every additional source.
                        "multi-source",
                        context.now(),
                        context.leakInput().externalMessageLink(),
                        "Bir nechta tashqi manbada (%d ta) e'lon nusxalash qayd etilgan"
                                .formatted(context.distinctLeakSourcesCount()),
                        Map.of("distinctSources", context.distinctLeakSourcesCount())));
    }
}
