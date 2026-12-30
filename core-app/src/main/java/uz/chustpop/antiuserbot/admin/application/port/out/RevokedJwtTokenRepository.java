package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;

public interface RevokedJwtTokenRepository {

    boolean isRevoked(String jti);

    void revokeIfAbsent(String jti, String subject, Instant expiresAt, Instant now);

    int purgeExpired(Instant now);
}
