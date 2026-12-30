package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.RevokedJwtTokenRepository;

@Repository
public class RevokedJwtTokenPersistenceAdapter implements RevokedJwtTokenRepository {

    private final JdbcTemplate jdbcTemplate;

    public RevokedJwtTokenPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        Boolean exists =
                jdbcTemplate.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM revoked_jwt_tokens WHERE jti = ?)",
                        Boolean.class,
                        jti);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void revokeIfAbsent(String jti, String subject, Instant expiresAt, Instant now) {
        if (jti == null || jti.isBlank() || expiresAt == null || !expiresAt.isAfter(now)) {
            return;
        }
        jdbcTemplate.update(
                """
                INSERT INTO revoked_jwt_tokens (jti, revoked_by_subject, expires_at, revoked_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (jti) DO NOTHING
                """,
                jti,
                subject,
                Timestamp.from(expiresAt),
                Timestamp.from(now));
    }

    @Override
    public int purgeExpired(Instant now) {
        return jdbcTemplate.update(
                "DELETE FROM revoked_jwt_tokens WHERE expires_at < ?", Timestamp.from(now));
    }
}
