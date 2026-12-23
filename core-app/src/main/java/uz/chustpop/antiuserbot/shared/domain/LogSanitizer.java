package uz.chustpop.antiuserbot.shared.domain;

import java.util.regex.Pattern;

/**
 * Removes secrets and PII from free text before it is logged or persisted as an error message.
 *
 * <p>Defence in depth: Telegram clients never put the bot token into request URLs seen by exception
 * messages, but third-party exception texts are not under our control.
 */
public final class LogSanitizer {

    private static final int MAX_LENGTH = 500;

    /** Telegram bot token: {@code <bot id>:<35+ url-safe chars>}. */
    private static final Pattern BOT_TOKEN =
            Pattern.compile("(?<!\\d)\\d{5,12}:[A-Za-z0-9_-]{30,}");

    private static final Pattern SECRET_QUERY_PARAM =
            Pattern.compile("(?i)(token|secret|password|hash|code)=([^&\\s\"']+)");

    private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+");

    private LogSanitizer() {}

    public static String sanitize(String text) {
        String result = redact(text);
        if (result != null && result.length() > MAX_LENGTH) {
            result = result.substring(0, MAX_LENGTH) + "…";
        }
        return result;
    }

    /**
     * Redacts secrets and phone numbers without shortening the text (used for whole log events,
     * including stack traces).
     */
    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = BOT_TOKEN.matcher(text).replaceAll("[REDACTED_TOKEN]");
        result = SECRET_QUERY_PARAM.matcher(result).replaceAll("$1=[REDACTED]");
        result = BEARER.matcher(result).replaceAll("Bearer [REDACTED]");
        return PiiRedactor.maskPhones(result);
    }

    /** Message of a throwable, sanitized, falling back to its class name. */
    public static String describe(Throwable throwable) {
        if (throwable == null) {
            return "unknown error";
        }
        String message = throwable.getMessage();
        String type = throwable.getClass().getSimpleName();
        return message == null || message.isBlank() ? type : type + ": " + sanitize(message);
    }
}
