package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.AdminLoginCodeRepository;

@Repository
public class AdminLoginCodePersistenceAdapter implements AdminLoginCodeRepository {

    private final JdbcTemplate jdbcTemplate;

    public AdminLoginCodePersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void insertCode(
            byte[] codeHash, long telegramUserId, String role, Instant expiresAt, Instant now) {
        jdbcTemplate.update(
                """
                INSERT INTO admin_login_codes (code_hash, telegram_user_id, role, expires_at, used_at, created_at)
                VALUES (?, ?, ?, ?, NULL, ?)
                """,
                codeHash,
                telegramUserId,
                role,
                Timestamp.from(expiresAt),
                Timestamp.from(now));
    }

    @Override
    public Optional<VerifiedLoginCode> consumeValidCode(byte[] codeHash, Instant now) {
        Timestamp nowTs = Timestamp.from(now);
        List<VerifiedLoginCode> rows =
                jdbcTemplate.query(
                        """
                        UPDATE admin_login_codes
                        SET used_at = ?
                        WHERE code_hash = ?
                          AND used_at IS NULL
                          AND expires_at > ?
                        RETURNING telegram_user_id, role
                        """,
                        (rs, rowNum) ->
                                new VerifiedLoginCode(
                                        rs.getLong("telegram_user_id"), rs.getString("role")),
                        nowTs,
                        codeHash,
                        nowTs);
        return rows.stream().findFirst();
    }
}
