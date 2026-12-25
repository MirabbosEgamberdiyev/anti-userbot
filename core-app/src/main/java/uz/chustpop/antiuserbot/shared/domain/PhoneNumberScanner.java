package uz.chustpop.antiuserbot.shared.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Finds Uzbekistan phone numbers in free text, including deliberately obfuscated forms.
 *
 * <p>Handled obfuscations: spaces, dots, dashes, slashes, brackets, underscores, bullets, emoji or
 * other symbols between digits, keycap emoji ({@code 9️⃣0️⃣}), zero-width characters, non-ASCII
 * digits (Arabic-Indic, full-width, circled, superscript) and the letter {@code O}/{@code О}
 * written instead of zero between two digits.
 *
 * <p>To keep false positives low (prices, dates, card numbers) a phone must start and end on a
 * digit-group boundary, i.e. it cannot be cut out of the middle of a longer number such as {@code
 * 8600123456789012}.
 */
public final class PhoneNumberScanner {

    /** Mobile and fixed-line operator prefixes used in Uzbekistan. */
    public static final Set<String> OPERATOR_PREFIXES =
            Set.of(
                    "90", "91", "93", "94", "95", "97", "98", "99", "88", "77", "50", "55", "33",
                    "20", "71", "78");

    /** How people group the nine digits, see {@link #grouping}. */
    private static final Set<String> USUAL_GROUPINGS =
            Set.of("9", "27", "234", "2322", "3222", "522");

    private static final int MAX_SEPARATORS_BETWEEN_DIGITS = 4;

    /** A phone found in the text: {@code [start, end)} char range and the E.164 form. */
    public record PhoneMatch(int start, int end, String e164) {}

    private record DigitToken(int digit, int start, int end, int group) {}

    /** One way to cut a phone out of a digit run; a higher score looks more like a phone. */
    private record Candidate(int from, int length, String national, int score) {}

    private PhoneNumberScanner() {}

    /** Phones with a known Uzbek operator prefix. */
    public static List<PhoneMatch> scan(String text) {
        return scan(text, true);
    }

    /**
     * @param requireKnownOperator when false, any group-aligned 9-digit (or 998 + 9-digit) number
     *     is reported; used for PII masking where over-masking is the safe failure mode.
     */
    public static List<PhoneMatch> scan(String text, boolean requireKnownOperator) {
        List<PhoneMatch> result = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        List<PhoneMatch> raw = new ArrayList<>();
        for (List<DigitToken> run : digitRuns(text)) {
            findInRun(run, requireKnownOperator, raw);
        }
        for (PhoneMatch match : raw) {
            int start = match.start();
            if (start > 0 && text.charAt(start - 1) == '+') {
                start--;
            }
            result.add(new PhoneMatch(start, match.end(), match.e164()));
        }
        return result;
    }

    /**
     * Times, dates and counts often stand right before a phone ("20:00 +998 90 123 45 67"), so one
     * run can be cut into nine digits in several ways. The most phone-like cut wins, not the
     * leftmost one.
     */
    private static void findInRun(
            List<DigitToken> run, boolean requireKnownOperator, List<PhoneMatch> out) {
        List<Candidate> candidates = new ArrayList<>();
        for (int i = 0; i < run.size(); i++) {
            if (startsGroup(run, i)) {
                addCandidate(run, i, 12, requireKnownOperator, candidates);
                addCandidate(run, i, 9, requireKnownOperator, candidates);
            }
        }
        candidates.sort(
                Comparator.comparingInt(Candidate::score)
                        .reversed()
                        .thenComparingInt(Candidate::from));
        boolean[] taken = new boolean[run.size()];
        List<Candidate> chosen = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (isFree(taken, candidate)) {
                Arrays.fill(taken, candidate.from(), candidate.from() + candidate.length(), true);
                chosen.add(candidate);
            }
        }
        chosen.sort(Comparator.comparingInt(Candidate::from));
        for (Candidate c : chosen) {
            out.add(
                    new PhoneMatch(
                            run.get(c.from()).start(),
                            run.get(c.from() + c.length() - 1).end(),
                            "+998" + c.national()));
        }
    }

    private static boolean isFree(boolean[] taken, Candidate candidate) {
        for (int k = candidate.from(); k < candidate.from() + candidate.length(); k++) {
            if (taken[k]) {
                return false;
            }
        }
        return true;
    }

    private static void addCandidate(
            List<DigitToken> run,
            int from,
            int length,
            boolean requireKnownOperator,
            List<Candidate> out) {
        if (from + length > run.size() || !endsGroup(run, from + length - 1)) {
            return;
        }
        StringBuilder digits = new StringBuilder(length);
        for (int k = from; k < from + length; k++) {
            digits.append(run.get(k).digit());
        }
        boolean withCountryCode = length == 12;
        if (withCountryCode && !digits.toString().startsWith("998")) {
            return;
        }
        String national = withCountryCode ? digits.substring(3) : digits.toString();
        boolean knownOperator = OPERATOR_PREFIXES.contains(national.substring(0, 2));
        if (requireKnownOperator && !knownOperator) {
            return;
        }
        int score = knownOperator ? 1 : 0;
        if (withCountryCode) {
            score += 4;
        } else if (USUAL_GROUPINGS.contains(grouping(run, from, length))) {
            score += 2;
        }
        out.add(new Candidate(from, length, national, score));
    }

    /** Sizes of the digit groups, e.g. "2322" for {@code 90 123 45 67}. */
    private static String grouping(List<DigitToken> run, int from, int length) {
        StringBuilder sizes = new StringBuilder();
        int size = 0;
        for (int k = from; k < from + length; k++) {
            size++;
            if (endsGroup(run, k)) {
                sizes.append(size);
                size = 0;
            }
        }
        return sizes.toString();
    }

    private static boolean startsGroup(List<DigitToken> run, int index) {
        return index == 0 || run.get(index - 1).group() != run.get(index).group();
    }

    private static boolean endsGroup(List<DigitToken> run, int index) {
        return index == run.size() - 1 || run.get(index + 1).group() != run.get(index).group();
    }

    /** Splits the text into runs of digits that are only separated by "harmless" characters. */
    private static List<List<DigitToken>> digitRuns(String text) {
        List<List<DigitToken>> runs = new ArrayList<>();
        List<DigitToken> current = new ArrayList<>();
        int group = 0;
        int separatorsSinceDigit = 0;
        boolean lastWasDigit = false;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int len = Character.charCount(cp);
            int digit = digitValue(cp);
            if (digit < 0 && isLetterZero(cp) && !current.isEmpty() && lastWasDigit) {
                // "9O 123 45 67" or a trailing "...45 6O": an O glued to a digit is a zero unless
                // it starts a word ("1Odam").
                if (nextSignificantDigit(text, i + len) >= 0 || !startsWord(text, i + len)) {
                    digit = 0;
                }
            }
            if (digit >= 0) {
                if (!lastWasDigit && !current.isEmpty()) {
                    group++;
                }
                current.add(new DigitToken(digit, i, i + len, group));
                lastWasDigit = true;
                separatorsSinceDigit = 0;
            } else if (isSeparator(cp) && !current.isEmpty()) {
                if (!isInvisible(cp)) {
                    lastWasDigit = false;
                    separatorsSinceDigit++;
                }
                if (separatorsSinceDigit > MAX_SEPARATORS_BETWEEN_DIGITS) {
                    runs.add(current);
                    current = new ArrayList<>();
                    lastWasDigit = false;
                    separatorsSinceDigit = 0;
                }
            } else if (!current.isEmpty()) {
                runs.add(current);
                current = new ArrayList<>();
                lastWasDigit = false;
                separatorsSinceDigit = 0;
            }
            i += len;
        }
        if (!current.isEmpty()) {
            runs.add(current);
        }
        return runs;
    }

    /**
     * Next digit after a letter O used as a zero ("9O-123-45-67", "9O 123 45 67"): skips other
     * letter-O zeros and up to {@value #MAX_SEPARATORS_BETWEEN_DIGITS} separators, so a word such
     * as "9 Oktyabr" or "1Odam" is never read as a number.
     */
    private static int nextSignificantDigit(String text, int from) {
        int i = from;
        int separators = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int digit = digitValue(cp);
            if (digit >= 0) {
                return digit;
            }
            if (isInvisible(cp) || isLetterZero(cp)) {
                i += Character.charCount(cp);
                continue;
            }
            if (!isSeparator(cp) || ++separators > MAX_SEPARATORS_BETWEEN_DIGITS) {
                return -1;
            }
            i += Character.charCount(cp);
        }
        return -1;
    }

    private static int digitValue(int cp) {
        if (Character.isDigit(cp)) {
            return Character.digit(cp, 10);
        }
        int type = Character.getType(cp);
        if (type == Character.OTHER_NUMBER) {
            int value = Character.getNumericValue(cp);
            if (value >= 0 && value <= 9) {
                return value;
            }
        }
        return -1;
    }

    private static boolean startsWord(String text, int from) {
        if (from >= text.length()) {
            return false;
        }
        int cp = text.codePointAt(from);
        return Character.isLetter(cp) && !isLetterZero(cp);
    }

    private static boolean isLetterZero(int cp) {
        return cp == 'o' || cp == 'O' || cp == 'о' || cp == 'О';
    }

    private static boolean isInvisible(int cp) {
        return (cp >= 0x200B && cp <= 0x200F)
                || cp == 0x2060
                || cp == 0xFEFF
                || cp == 0x00AD
                || (cp >= 0xFE00 && cp <= 0xFE0F)
                || cp == 0x20E3;
    }

    private static boolean isSeparator(int cp) {
        if (isInvisible(cp) || Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
            return true;
        }
        if ("-.()/_*·•–—,+|\\[]{}~=:".indexOf(cp) >= 0) {
            return true;
        }
        int type = Character.getType(cp);
        return type == Character.OTHER_SYMBOL
                || type == Character.MATH_SYMBOL
                || type == Character.DASH_PUNCTUATION
                || type == Character.SURROGATE;
    }
}
