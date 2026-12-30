package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.UserPreferenceRepository;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;

@Repository
public class UserPreferencePersistenceAdapter implements UserPreferenceRepository {

    private final JdbcTemplate jdbcTemplate;

    public UserPreferencePersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<BotLanguage> findLanguage(long telegramUserId) {
        List<String> rows =
                jdbcTemplate.query(
                        "SELECT language_code FROM user_preferences WHERE telegram_user_id = ?",
                        (rs, rowNum) -> rs.getString("language_code"),
                        telegramUserId);
        return rows.isEmpty()
                ? Optional.empty()
                : Optional.of(BotLanguage.fromCode(rows.getFirst()));
    }

    @Override
    public void saveLanguage(long telegramUserId, BotLanguage language, Instant now) {
        jdbcTemplate.update(
                """
                INSERT INTO user_preferences (telegram_user_id, language_code, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT (telegram_user_id) DO UPDATE
                SET language_code = EXCLUDED.language_code,
                    updated_at = EXCLUDED.updated_at
                """,
                telegramUserId,
                language.code(),
                Timestamp.from(now));
    }
}
