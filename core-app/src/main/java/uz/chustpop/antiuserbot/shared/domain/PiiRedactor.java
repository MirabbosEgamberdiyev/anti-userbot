package uz.chustpop.antiuserbot.shared.domain;

import java.util.List;

/** Masks phone numbers and personal strings before persistence in plain-text columns or logs. */
public final class PiiRedactor {

    private PiiRedactor() {}

    /**
     * Replaces every phone-like number (including obfuscated ones, see {@link PhoneNumberScanner})
     * with {@code +998XX*****YY}. Over-masking is the safe failure mode, so unknown operator
     * prefixes are masked too.
     */
    public static String maskPhones(String input) {
        if (input == null || input.isBlank()) {
            return input;
        }
        List<PhoneNumberScanner.PhoneMatch> matches = PhoneNumberScanner.scan(input, false);
        if (matches.isEmpty()) {
            return input;
        }
        StringBuilder sb = new StringBuilder(input.length());
        int cursor = 0;
        for (PhoneNumberScanner.PhoneMatch match : matches) {
            sb.append(input, cursor, match.start());
            sb.append(maskSinglePhone(match.e164()));
            cursor = match.end();
        }
        sb.append(input, cursor, input.length());
        return sb.toString();
    }

    public static String maskSinglePhone(String e164Phone) {
        if (e164Phone == null || e164Phone.length() < 6) {
            return "***";
        }
        int visiblePrefix = Math.min(6, e164Phone.length() - 2);
        return e164Phone.substring(0, visiblePrefix)
                + "*".repeat(Math.max(1, e164Phone.length() - visiblePrefix - 2))
                + e164Phone.substring(e164Phone.length() - 2);
    }
}
