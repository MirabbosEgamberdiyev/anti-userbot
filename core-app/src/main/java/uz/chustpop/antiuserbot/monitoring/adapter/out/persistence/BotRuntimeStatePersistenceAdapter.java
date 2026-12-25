package uz.chustpop.antiuserbot.monitoring.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;

@Repository
public class BotRuntimeStatePersistenceAdapter implements BotRuntimeStateRepository {

    private static final String KEY_BOT = "telegram.bot";
    private static final String KEY_POLLING_OFFSET = "telegram.polling_offset";
    private static final String KEY_MONITORED_GROUP = "telegram.monitored_group";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public BotRuntimeStatePersistenceAdapter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<Long> findPollingNextOffset() {
        return findNumber(KEY_POLLING_OFFSET, "nextOffset");
    }

    @Override
    public void savePollingNextOffset(long nextOffset, Instant now) {
        upsertState(KEY_POLLING_OFFSET, Map.of("nextOffset", nextOffset), now);
    }

    @Override
    public Optional<Long> findBotId() {
        return findNumber(KEY_BOT, "botId");
    }

    @Override
    public void saveBotId(long botId, Instant now) {
        upsertState(KEY_BOT, Map.of("botId", botId), now);
    }

    @Override
    @Transactional
    public void switchBot(long botId, Instant now) {
        jdbcTemplate.update(
                "DELETE FROM bot_runtime_state WHERE state_key = ?", KEY_POLLING_OFFSET);
        jdbcTemplate.update("DELETE FROM processed_updates");
        saveBotId(botId, now);
    }

    @Override
    public Optional<LinkedGroupState> findLinkedGroup() {
        return jdbcTemplate
                .query(
                        "SELECT state_value::text, updated_at FROM bot_runtime_state WHERE state_key = ?",
                        (rs, rowNum) ->
                                parseLinkedGroup(rs.getString(1), rs.getTimestamp(2).toInstant()),
                        KEY_MONITORED_GROUP)
                .stream()
                .flatMap(Optional::stream)
                .findFirst();
    }

    @Override
    public void saveLinkedGroup(long chatId, String title, Instant now) {
        upsertState(
                KEY_MONITORED_GROUP,
                Map.of("chatId", chatId, "title", title != null ? title : ""),
                now);
    }

    @Override
    public void clearLinkedGroup() {
        jdbcTemplate.update(
                "DELETE FROM bot_runtime_state WHERE state_key = ?", KEY_MONITORED_GROUP);
    }

    private void upsertState(String key, Map<String, Object> value, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                """
                INSERT INTO bot_runtime_state (state_key, state_value, updated_at, version)
                VALUES (?, ?::jsonb, ?, 0)
                ON CONFLICT (state_key) DO UPDATE SET
                    state_value = EXCLUDED.state_value,
                    updated_at = EXCLUDED.updated_at,
                    version = bot_runtime_state.version + 1
                """,
                key,
                toJson(value),
                ts);
    }

    private Optional<Long> findNumber(String key, String field) {
        return jdbcTemplate
                .query(
                        "SELECT state_value::text FROM bot_runtime_state WHERE state_key = ?",
                        (rs, rowNum) -> parseNumber(rs.getString(1), field),
                        key)
                .stream()
                .flatMap(Optional::stream)
                .findFirst();
    }

    private Optional<Long> parseNumber(String json, String field) {
        try {
            JsonNode node = objectMapper.readTree(json).path(field);
            return node.isNumber() ? Optional.of(node.asLong()) : Optional.empty();
        } catch (JsonProcessingException ex) {
            return Optional.empty();
        }
    }

    private Optional<LinkedGroupState> parseLinkedGroup(String json, Instant updatedAt) {
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode chatIdNode = root.path("chatId");
            if (!chatIdNode.isNumber() || chatIdNode.asLong() == 0L) {
                return Optional.empty();
            }
            String title = root.path("title").asText(null);
            return Optional.of(new LinkedGroupState(chatIdNode.asLong(), title, updatedAt));
        } catch (JsonProcessingException ex) {
            return Optional.empty();
        }
    }

    private String toJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize runtime state", ex);
        }
    }
}
