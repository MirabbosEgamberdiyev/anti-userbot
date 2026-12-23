package uz.chustpop.antiuserbot.detection.domain;

import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;

public final class B1JoinWaveSignalEvaluator implements SignalEvaluator {

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        if (!context.joinEvent() || context.recentJoinersCount() < context.b1MinWaveSize()) {
            return Optional.empty();
        }
        String bucket = context.now().truncatedTo(ChronoUnit.HOURS).toString();
        return Optional.of(
                new SignalFinding(
                        SignalCode.B1,
                        "join-wave-" + bucket,
                        context.now(),
                        null,
                        "Qisqa vaqt oralig'ida ommaviy qo'shilish to'lqini ichida kirdi (%d ta a'zo)"
                                .formatted(context.recentJoinersCount()),
                        Map.of("recentJoinersCount", context.recentJoinersCount())));
    }
}
