package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.Optional;

public interface AdminLoginCodeRepository {

    void insertCode(
            byte[] codeHash, long telegramUserId, String role, Instant expiresAt, Instant now);

    Optional<VerifiedLoginCode> consumeValidCode(byte[] codeHash, Instant now);

    record VerifiedLoginCode(long telegramUserId, String role) {}
}
