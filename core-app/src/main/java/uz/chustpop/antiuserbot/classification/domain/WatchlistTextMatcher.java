package uz.chustpop.antiuserbot.classification.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Matches user profiles, usernames, message texts, and added-bot usernames against configurable
 * scraper watchlist patterns. Resilient against zero-width obfuscation and Cyrillic/Latin
 * homoglyphs.
 */
public final class WatchlistTextMatcher {

    private WatchlistTextMatcher() {}

    public static String fold(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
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
        return sb.toString()
                .replace('ʻ', '\'')
                .replace('’', '\'')
                .replace('‘', '\'')
                .replace('ʼ', '\'')
                .replace('`', '\'')
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static boolean matches(String patternType, String patternValue, String candidateText) {
        if (patternType == null || patternValue == null || candidateText == null) {
            return false;
        }
        String foldedPattern = fold(patternValue);
        String foldedText = fold(candidateText);
        if (foldedPattern.isEmpty() || foldedText.isEmpty()) {
            return false;
        }
        return switch (patternType.toUpperCase(Locale.ROOT)) {
            case "BOT_USERNAME", "ADMIN_USERNAME" -> {
                String cleanHandle =
                        foldedPattern.startsWith("@") ? foldedPattern.substring(1) : foldedPattern;
                if (cleanHandle.isEmpty()) {
                    yield false;
                }
                Pattern p =
                        Pattern.compile(
                                "(?<![a-z0-9_])@?" + Pattern.quote(cleanHandle) + "(?![a-z0-9_])");
                yield p.matcher(foldedText).find();
            }
            case "INVITE_LINK", "TEXT_PHRASE" -> foldedText.contains(foldedPattern);
            default -> false;
        };
    }

    private static int foldHomoglyph(int cp) {
        return switch (cp) {
            case 'а' -> 'a';
            case 'в' -> 'b';
            case 'е' -> 'e';
            case 'і' -> 'i';
            case 'к' -> 'k';
            case 'м' -> 'm';
            case 'н' -> 'h';
            case 'о' -> 'o';
            case 'р' -> 'p';
            case 'с' -> 'c';
            case 'т' -> 't';
            case 'у' -> 'y';
            case 'х' -> 'x';
            default -> cp;
        };
    }
}
