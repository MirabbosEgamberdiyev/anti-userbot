package uz.chustpop.antiuserbot.classification.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

/**
 * Normalizes Uzbek Latin/Cyrillic and Russian text into a canonical lowercase Latin form for
 * deterministic rule matching.
 *
 * <p>Steps: Unicode NFKC (full-width and stylised letters become plain ones), removal of invisible
 * characters, locale-independent lower-casing, apostrophe unification, Cyrillic → Latin
 * transliteration (with homoglyph handling for mixed-script words such as {@code "рoр"}), chat
 * spellings ({@code 4ust → chust}, {@code towkent → toshkent}) and collapsing of letters repeated
 * three or more times ({@code odaaaam → odam}).
 */
public final class TextNormalizer {

    private static final Map<Character, String> CYRILLIC_TO_LATIN =
            Map.ofEntries(
                    Map.entry('а', "a"),
                    Map.entry('б', "b"),
                    Map.entry('в', "v"),
                    Map.entry('г', "g"),
                    Map.entry('ғ', "g'"),
                    Map.entry('д', "d"),
                    Map.entry('е', "e"),
                    Map.entry('ё', "yo"),
                    Map.entry('ж', "j"),
                    Map.entry('з', "z"),
                    Map.entry('и', "i"),
                    Map.entry('і', "i"),
                    Map.entry('й', "y"),
                    Map.entry('к', "k"),
                    Map.entry('қ', "q"),
                    Map.entry('л', "l"),
                    Map.entry('м', "m"),
                    Map.entry('н', "n"),
                    Map.entry('о', "o"),
                    Map.entry('п', "p"),
                    Map.entry('р', "r"),
                    Map.entry('с', "s"),
                    Map.entry('т', "t"),
                    Map.entry('у', "u"),
                    Map.entry('ў', "o'"),
                    Map.entry('ф', "f"),
                    Map.entry('х', "x"),
                    Map.entry('ҳ', "h"),
                    Map.entry('ц', "ts"),
                    Map.entry('ч', "ch"),
                    Map.entry('ш', "sh"),
                    Map.entry('щ', "sh"),
                    Map.entry('ъ', "'"),
                    Map.entry('ы', "i"),
                    Map.entry('ь', ""),
                    Map.entry('э', "e"),
                    Map.entry('ю', "yu"),
                    Map.entry('я', "ya"));

    /** Cyrillic letters that look like Latin ones; used only inside mixed-script words. */
    private static final Map<Character, Character> CYRILLIC_HOMOGLYPHS =
            Map.ofEntries(
                    Map.entry('а', 'a'),
                    Map.entry('в', 'b'),
                    Map.entry('е', 'e'),
                    Map.entry('і', 'i'),
                    Map.entry('к', 'k'),
                    Map.entry('м', 'm'),
                    Map.entry('н', 'h'),
                    Map.entry('о', 'o'),
                    Map.entry('р', 'p'),
                    Map.entry('с', 'c'),
                    Map.entry('т', 't'),
                    Map.entry('у', 'y'),
                    Map.entry('х', 'x'));

    private TextNormalizer() {}

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        text = stripInvisible(text).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(text.length());
        for (String word : text.split("(?<=\\s)|(?=\\s)")) {
            appendTransliterated(sb, word);
        }
        String latin =
                sb.toString().replaceAll("[^a-z0-9'+:\\-\\s]", " ").replaceAll("\\s+", " ").trim();
        return applyChatSpellings(latin);
    }

    private static String stripInvisible(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        text.codePoints()
                .filter(
                        cp ->
                                !(cp >= 0x200B && cp <= 0x200F)
                                        && cp != 0x2060
                                        && cp != 0xFEFF
                                        && cp != 0x00AD
                                        && !(cp >= 0xFE00 && cp <= 0xFE0F)
                                        && Character.getType(cp) != Character.NON_SPACING_MARK)
                .forEach(sb::appendCodePoint);
        return sb.toString();
    }

    private static void appendTransliterated(StringBuilder sb, String word) {
        boolean hasLatin = false;
        boolean hasCyrillic = false;
        for (int i = 0; i < word.length(); i++) {
            char ch = word.charAt(i);
            if (ch >= 'a' && ch <= 'z') {
                hasLatin = true;
            } else if (Character.UnicodeBlock.of(ch) == Character.UnicodeBlock.CYRILLIC) {
                hasCyrillic = true;
            }
        }
        boolean mixedScript = hasLatin && hasCyrillic;
        for (int i = 0; i < word.length(); i++) {
            char ch = word.charAt(i);
            if (isApostrophe(ch)) {
                sb.append('\'');
                continue;
            }
            if (mixedScript) {
                Character homoglyph = CYRILLIC_HOMOGLYPHS.get(ch);
                if (homoglyph != null) {
                    sb.append(homoglyph);
                    continue;
                }
            }
            String mapped = CYRILLIC_TO_LATIN.get(ch);
            sb.append(mapped != null ? mapped : String.valueOf(ch));
        }
    }

    private static boolean isApostrophe(char ch) {
        return ch == 'ʻ' || ch == '’' || ch == '‘' || ch == 'ʼ' || ch == 'ʹ' || ch == '`'
                || ch == '´' || ch == '′';
    }

    /** After these a glued 4 is a count: "4ta odam", "4kishi". */
    private static final String COUNTED_WORDS =
            "(?:ta|odam|kishi|nafar|yo'?lovchi|joy|chelovek|passajir)";

    /**
     * Uzbek chat spellings: digit 4 used for "ch" inside a word, "w" for "sh" (Uzbek Latin has no
     * w), and letters repeated three or more times.
     */
    private static String applyChatSpellings(String text) {
        String result =
                text.replaceAll(
                        "(?<=[a-z'])4(?=[a-z])|\\b4(?!" + COUNTED_WORDS + ")(?=[a-z]{2})", "ch");
        result = result.replaceAll("(?<=[a-z])w|w(?=[a-z])", "sh");
        result = result.replaceAll("([a-z])\\1{2,}", "$1");
        return result;
    }
}
