package uz.chustpop.antiuserbot.detection.domain;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class C1ProfileLinkSignalEvaluator implements SignalEvaluator {

    private static final Pattern LINK_PATTERN =
            Pattern.compile(
                    "(?:t\\.me/|telegram\\.me/|@[a-zA-Z0-9_]{4,}(?:bot|taxi|taksi|pop|chust))",
                    Pattern.CASE_INSENSITIVE);

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        String combined =
                String.join(
                        " ",
                        context.bio() != null ? context.bio() : "",
                        context.firstName() != null ? context.firstName() : "",
                        context.lastName() != null ? context.lastName() : "",
                        context.username() != null ? "@" + context.username() : "");
        if (!LINK_PATTERN.matcher(combined).find()) {
            return Optional.empty();
        }
        return Optional.of(
                new SignalFinding(
                        SignalCode.C1,
                        "profile-link",
                        context.now(),
                        null,
                        "Profil bio, ism yoki username'da boshqa taxi guruh/bot havolasi aniqlandi",
                        Map.of("matchedField", "profile")));
    }
}
