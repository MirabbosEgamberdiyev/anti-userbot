package uz.chustpop.antiuserbot.detection.domain;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

public final class C2WeakProfileSignalEvaluator implements SignalEvaluator {

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        boolean noUsername = context.username() == null || context.username().isBlank();
        // null = Telegram was not asked or did not answer, which proves nothing.
        boolean noPhoto = Boolean.FALSE.equals(context.hasProfilePhoto());
        boolean recentJoin =
                context.joinedAt() != null
                        && Duration.between(context.joinedAt(), context.now()).toHours()
                                <= context.c2RecentJoinHours();
        if (!(noUsername && noPhoto && recentJoin)) {
            return Optional.empty();
        }
        return Optional.of(
                new SignalFinding(
                        SignalCode.C2,
                        "weak-profile",
                        context.now(),
                        null,
                        "Username yo'q, profil rasmi yo'q va yaqinda guruhga qo'shilgan",
                        Map.of("recentJoin", true)));
    }
}
