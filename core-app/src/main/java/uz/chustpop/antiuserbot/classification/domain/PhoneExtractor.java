package uz.chustpop.antiuserbot.classification.domain;

import java.util.List;
import java.util.Optional;
import uz.chustpop.antiuserbot.shared.domain.PhoneNumberScanner;

/** Extracts Uzbekistan phone numbers and normalizes them to E.164 (+998XXXXXXXXX). */
public final class PhoneExtractor {

    private PhoneExtractor() {}

    public static Optional<String> extractE164(String text) {
        List<PhoneNumberScanner.PhoneMatch> matches = PhoneNumberScanner.scan(text);
        return matches.isEmpty() ? Optional.empty() : Optional.of(matches.get(0).e164());
    }

    /** All distinct phones in order of appearance. */
    public static List<String> extractAllE164(String text) {
        return PhoneNumberScanner.scan(text).stream()
                .map(PhoneNumberScanner.PhoneMatch::e164)
                .distinct()
                .toList();
    }

    /** Replaces phones with a {@code <phone>} marker so that SimHash ignores the number itself. */
    public static String stripPhonesForHashing(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return "";
        }
        List<PhoneNumberScanner.PhoneMatch> matches =
                PhoneNumberScanner.scan(normalizedText, false);
        StringBuilder sb = new StringBuilder(normalizedText.length());
        int cursor = 0;
        for (PhoneNumberScanner.PhoneMatch match : matches) {
            sb.append(normalizedText, cursor, match.start()).append(" <phone> ");
            cursor = match.end();
        }
        sb.append(normalizedText, cursor, normalizedText.length());
        return sb.toString().replaceAll("\\s+", " ").trim();
    }
}
