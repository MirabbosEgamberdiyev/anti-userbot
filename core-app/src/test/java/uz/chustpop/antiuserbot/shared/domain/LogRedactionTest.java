package uz.chustpop.antiuserbot.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.json.JsonWriter;
import uz.chustpop.antiuserbot.shared.config.RedactingLogJsonMembersCustomizer;

class LogRedactionTest {

    private static final String TOKEN = "1234567890:AAHabcdefghijklmnopqrstuvwxyz0123456";

    @Test
    void redactsBotTokenInsideBotApiUrl() {
        // Exactly what RestClient puts into I/O exception messages.
        String message =
                "I/O error on POST request for \"https://api.telegram.org/bot"
                        + TOKEN
                        + "/sendMessage\": Connection reset";

        String redacted = LogSanitizer.redact(message);

        assertThat(redacted).doesNotContain(TOKEN).doesNotContain("AAHabcdefghij");
        assertThat(redacted).contains("/bot[REDACTED_TOKEN]/sendMessage");
    }

    @Test
    void redactsStandaloneTokenSecretParamsBearerAndPhones() {
        String message =
                "token "
                        + TOKEN
                        + " url=https://x/y?secret=abc123&ok=1 Authorization: Bearer eyJhbGciOi.x.y"
                        + " tel +998 90 123 45 67";

        String redacted = LogSanitizer.redact(message);

        assertThat(redacted)
                .doesNotContain(TOKEN)
                .doesNotContain("abc123")
                .doesNotContain("eyJhbGciOi")
                .doesNotContain("123 45 67")
                .contains("secret=[REDACTED]")
                .contains("Bearer [REDACTED]");
    }

    @Test
    void doesNotMangleOrdinaryIdsAndTimestamps() {
        String message = "chatId=-1001234567890 updateId=500 at 2026-12-23T10:00:00Z";
        assertThat(LogSanitizer.redact(message)).isEqualTo(message);
    }

    @Test
    void sanitizeTruncatesButRedactKeepsFullLength() {
        String longText = "x".repeat(2000);
        assertThat(LogSanitizer.sanitize(longText).length()).isLessThanOrEqualTo(503);
        assertThat(LogSanitizer.redact(longText)).hasSize(2000);
    }

    @Test
    void structuredLogCustomizerRedactsEveryStringMember() {
        JsonWriter<Map<String, String>> writer =
                JsonWriter.of(
                        members -> {
                            members.add("message", m -> m.get("message"));
                            members.add("error.stack_trace", m -> m.get("stack"));
                            new RedactingLogJsonMembersCustomizer().customize(cast(members));
                        });
        Map<String, String> event = new LinkedHashMap<>();
        event.put("message", "Failed https://api.telegram.org/bot" + TOKEN + "/getUpdates");
        event.put("stack", "at x(Y.java:1) caused by phone 901234567 token " + TOKEN);

        String json = writer.writeToString(event);

        assertThat(json).doesNotContain(TOKEN).contains("[REDACTED_TOKEN]");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static JsonWriter.Members<Object> cast(JsonWriter.Members<?> members) {
        return (JsonWriter.Members) members;
    }
}
