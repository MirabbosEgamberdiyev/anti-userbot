package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.SettingsRepository;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;
import uz.chustpop.antiuserbot.shared.domain.OptimisticConcurrencyException;

@Repository
public class SettingsPersistenceAdapter implements SettingsRepository {

    private static final String KEY_DETECTION = "detection.thresholds";
    private static final String KEY_ADMIN_IDS = "telegram.admin_ids";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public SettingsPersistenceAdapter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<StoredDetectionSettings> findDetectionSettings() {
        return jdbcTemplate
                .query(
                        "SELECT setting_value::text, version FROM settings WHERE setting_key = ?",
                        (rs, rowNum) -> {
                            DetectionThresholds parsed = parseDetection(rs.getString(1));
                            return new StoredDetectionSettings(parsed, rs.getLong(2));
                        },
                        KEY_DETECTION)
                .stream()
                .findFirst();
    }

    @Override
    public StoredDetectionSettings updateDetectionSettings(
            DetectionThresholds updated, Optional<Long> expectedVersion, Instant now) {
        String json = toJson(updated);
        Timestamp ts = Timestamp.from(now);
        int rows;
        if (expectedVersion.isPresent()) {
            rows =
                    jdbcTemplate.update(
                            """
                    UPDATE settings
                    SET setting_value = ?::jsonb, updated_at = ?, version = version + 1
                    WHERE setting_key = ? AND version = ?
                    """,
                            json,
                            ts,
                            KEY_DETECTION,
                            expectedVersion.get());
            if (rows == 0) {
                throw new OptimisticConcurrencyException("Detection settings version conflict");
            }
        } else {
            rows =
                    jdbcTemplate.update(
                            """
                    UPDATE settings
                    SET setting_value = ?::jsonb, updated_at = ?, version = version + 1
                    WHERE setting_key = ?
                    """,
                            json,
                            ts,
                            KEY_DETECTION);
            if (rows == 0) {
                throw new IllegalStateException("Missing setting_key=" + KEY_DETECTION);
            }
        }
        return findDetectionSettings()
                .orElseThrow(() -> new IllegalStateException("Missing updated detection settings"));
    }

    @Override
    public List<Long> findConfiguredAdminIds() {
        return jdbcTemplate
                .query(
                        "SELECT setting_value::text FROM settings WHERE setting_key = ?",
                        (rs, rowNum) -> parseAdminIds(rs.getString(1)),
                        KEY_ADMIN_IDS)
                .stream()
                .findFirst()
                .orElse(List.of());
    }

    private DetectionThresholds parseDetection(String json) {
        try {
            return objectMapper.readValue(json, DetectionThresholds.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid detection.thresholds JSON", e);
        }
    }

    private List<Long> parseAdminIds(String json) {
        try {
            JsonNode array = objectMapper.readTree(json).path("adminTelegramUserIds");
            List<Long> ids = new ArrayList<>();
            if (array.isArray()) {
                for (JsonNode node : array) {
                    if (node.isNumber()) {
                        ids.add(node.asLong());
                    }
                }
            }
            return List.copyOf(ids);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid telegram.admin_ids JSON", e);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize settings JSON", e);
        }
    }
}
