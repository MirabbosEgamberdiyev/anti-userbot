package uz.chustpop.antiuserbot.shared.config;

import org.springframework.boot.json.JsonWriter.Members;
import org.springframework.boot.json.JsonWriter.ValueProcessor;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Last line of defence for log output: every string written to the structured (ECS JSON) log -
 * message, MDC values, exception message and stack trace - has bot tokens, secret query parameters,
 * bearer tokens and phone numbers redacted, even when a library logs an exception whose message
 * contains a Bot API URL. Registered via {@code logging.structured.json.customizer}.
 */
public class RedactingLogJsonMembersCustomizer
        implements StructuredLoggingJsonMembersCustomizer<Object> {

    @Override
    public void customize(Members<Object> members) {
        members.applyingValueProcessor(ValueProcessor.of(String.class, LogSanitizer::redact));
    }
}
