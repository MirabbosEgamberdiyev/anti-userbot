package uz.chustpop.antiuserbot.worker.config;

import java.util.regex.Pattern;
import org.springframework.boot.json.JsonWriter.Members;
import org.springframework.boot.json.JsonWriter.ValueProcessor;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * Redacts bot tokens, secret parameters, bearer tokens and phone numbers (the TDLib account phone
 * may appear in TDLib's own log lines) from every string written to the structured log. Registered
 * via {@code logging.structured.json.customizer}.
 */
public class RedactingLogJsonMembersCustomizer
        implements StructuredLoggingJsonMembersCustomizer<Object> {

    private static final Pattern BOT_TOKEN =
            Pattern.compile("(?<!\\d)\\d{5,12}:[A-Za-z0-9_-]{30,}");
    private static final Pattern SECRET_PARAM =
            Pattern.compile(
                    "(?i)(token|secret|password|hash|code|api_hash|phone_number)([\"']?\\s*[=:]\\s*[\"']?)([^&\\s\"',}]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+");
    // International (+...) or Uzbek (998...) numbers. Bare digit runs are left alone so Telegram
    // chat and user ids (e.g. -1001234567890) stay readable in logs.
    private static final Pattern PHONE =
            Pattern.compile("(?<![\\w.])(?:\\+\\d|998)[\\d ()-]{6,16}\\d(?![\\w.])");

    @Override
    public void customize(Members<Object> members) {
        members.applyingValueProcessor(
                ValueProcessor.of(String.class, RedactingLogJsonMembersCustomizer::redact));
    }

    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = BOT_TOKEN.matcher(text).replaceAll("[REDACTED_TOKEN]");
        result = SECRET_PARAM.matcher(result).replaceAll("$1$2[REDACTED]");
        result = BEARER.matcher(result).replaceAll("Bearer [REDACTED]");
        return PHONE.matcher(result).replaceAll(m -> maskDigits(m.group()));
    }

    private static String maskDigits(String phone) {
        long digits = phone.chars().filter(Character::isDigit).count();
        if (digits < 9 || digits > 15) {
            return phone;
        }
        return "[REDACTED_PHONE]";
    }
}
