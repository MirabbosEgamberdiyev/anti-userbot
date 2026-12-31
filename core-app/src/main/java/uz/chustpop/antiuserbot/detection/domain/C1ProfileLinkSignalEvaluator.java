package uz.chustpop.antiuserbot.detection.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class C1ProfileLinkSignalEvaluator implements SignalEvaluator {

    private static final Pattern LINK_PATTERN =
            Pattern.compile(
                    "(?:t\\s*\\.\\s*me/|telegram\\s*\\.\\s*(?:me|dog)/|tg://resolve"
                            + "|(?:bit\\.ly|tinyurl\\.com|clck\\.ru|cutt\\.ly|t\\.co|goo\\.gl)/[a-z0-9_\\-]{3,}"
                            + "|@[a-z0-9_]{4,}(?:bot|taxi|taksi|pop|chust|toshkent|tashkent"
                            + "|elon|pochta|kanal|guruh|avto|dispatch))",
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
        String normalized = foldForLinkDetection(combined);
        if (!LINK_PATTERN.matcher(normalized).find()) {
            return Optional.empty();
        }
        return Optional.of(
                new SignalFinding(
                        SignalCode.C1,
                        "profile-link",
                        context.now(),
                        null,
                        "Profil bio, ism yoki username'da boshqa taxi guruh/kanal/bot havolasi aniqlandi",
                        Map.of("matchedField", "profile")));
    }

    /**
     * Removes zero-width obfuscation and folds Cyrillic homoglyphs (e.g. {@code t.mе/}) so
     * look-alike Telegram links in profile bios are still caught.
     */
    private static String foldForLinkDetection(String raw) {
        String nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(nfkc.length());
        nfkc.codePoints()
                .filter(
                        cp ->
                                !(cp >= 0x200B && cp <= 0x200F)
                                        && cp != 0x2060
                                        && cp != 0xFEFF
                                        && cp != 0x00AD)
                .forEach(cp -> sb.appendCodePoint(foldHomoglyph(cp)));
        return sb.toString();
    }

    private static int foldHomoglyph(int cp) {
        return switch (cp) {
            case 'а' -> 'a';
            case 'е' -> 'e';
            case 'і' -> 'i';
            case 'о' -> 'o';
            case 'р' -> 'p';
            case 'с' -> 'c';
            case 'т' -> 't';
            case 'х' -> 'x';
            case 'м' -> 'm';
            default -> cp;
        };
    }
}
