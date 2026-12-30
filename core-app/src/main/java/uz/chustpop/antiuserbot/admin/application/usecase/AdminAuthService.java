package uz.chustpop.antiuserbot.admin.application.usecase;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.AdminLoginCodeRepository;
import uz.chustpop.antiuserbot.admin.application.port.out.AdminLoginCodeRepository.VerifiedLoginCode;
import uz.chustpop.antiuserbot.admin.application.port.out.RevokedJwtTokenRepository;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Issues single-use login codes in Telegram admin chat and exchanges them for short-lived HS256 JWT
 * access tokens for the Web Admin UI / REST API.
 */
@Service
public class AdminAuthService {

    private static final String SELF_ISSUER = "anti-userbot";
    private static final char[] CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();

    private final AdminLoginCodeRepository codeRepository;
    private final RevokedJwtTokenRepository revokedTokenRepository;
    private final JwtEncoder jwtEncoder;
    private final AntiUserbotProperties properties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    public AdminAuthService(
            AdminLoginCodeRepository codeRepository,
            JwtEncoder jwtEncoder,
            AntiUserbotProperties properties,
            Clock clock) {
        this(codeRepository, null, jwtEncoder, properties, clock);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AdminAuthService(
            AdminLoginCodeRepository codeRepository,
            RevokedJwtTokenRepository revokedTokenRepository,
            JwtEncoder jwtEncoder,
            AntiUserbotProperties properties,
            Clock clock) {
        this.codeRepository = codeRepository;
        this.revokedTokenRepository = revokedTokenRepository;
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public void revokeSession(String jti, String subject, Instant expiresAt) {
        if (revokedTokenRepository == null || jti == null || jti.isBlank() || expiresAt == null) {
            return;
        }
        Instant now = clock.instant();
        if (!expiresAt.isAfter(now)) {
            return;
        }
        revokedTokenRepository.revokeIfAbsent(jti, subject, expiresAt, now);
    }

    @Transactional
    public IssuedCode issueOneTimeCode(long telegramUserId, String role) {
        String normalizedRole = normalizeRole(role);
        String rawCode = generateCode();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofMinutes(properties.ops().loginCodeTtlMinutes()));
        codeRepository.insertCode(sha256(rawCode), telegramUserId, normalizedRole, expiresAt, now);
        return new IssuedCode(rawCode, normalizedRole, expiresAt);
    }

    private static String normalizeRole(String role) {
        if (role == null || role.isBlank()) {
            return "ADMIN";
        }
        return switch (role.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "OWNER" -> "OWNER";
            case "VIEWER" -> "VIEWER";
            case "CLIENT_ADMIN" -> "CLIENT_ADMIN";
            case "CLIENT_VIEWER" -> "CLIENT_VIEWER";
            default -> "ADMIN";
        };
    }

    @Transactional
    public Optional<TokenGrant> exchangeCodeForToken(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return Optional.empty();
        }
        String secret = properties.security().jwtHmacSecretBase64();
        if (secret == null || secret.isBlank()) {
            return Optional.empty();
        }
        // Accept the code with or without the dash and in any case, as people type it.
        String compact = rawCode.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        if (compact.length() != 10) {
            return Optional.empty();
        }
        String cleaned = compact.substring(0, 5) + "-" + compact.substring(5);
        Instant now = clock.instant();
        Optional<VerifiedLoginCode> verifiedOpt =
                codeRepository.consumeValidCode(sha256(cleaned), now);
        if (verifiedOpt.isEmpty()) {
            return Optional.empty();
        }
        VerifiedLoginCode verified = verifiedOpt.get();
        long ttlSeconds = Duration.ofMinutes(properties.ops().jwtTtlMinutes()).toSeconds();
        Instant expiresAt = now.plusSeconds(ttlSeconds);

        String subject = "tg:" + verified.telegramUserId();
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .id(UuidV7.generate(clock).toString())
                        .issuer(SELF_ISSUER)
                        .subject(subject)
                        .issuedAt(now)
                        .expiresAt(expiresAt)
                        .claim("telegram_user_id", verified.telegramUserId())
                        .claim("roles", List.of(verified.role()))
                        .build();

        String jwt =
                jwtEncoder
                        .encode(
                                JwtEncoderParameters.from(
                                        JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                        .getTokenValue();
        return Optional.of(
                new TokenGrant(jwt, "Bearer", ttlSeconds, verified.role(), subject, expiresAt));
    }

    private String generateCode() {
        StringBuilder sb = new StringBuilder(11);
        for (int i = 0; i < 10; i++) {
            if (i == 5) {
                sb.append('-');
            }
            sb.append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)]);
        }
        return sb.toString();
    }

    private static byte[] sha256(String code) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public record IssuedCode(String code, String role, Instant expiresAt) {}

    public record TokenGrant(
            String accessToken,
            String tokenType,
            long expiresInSeconds,
            String role,
            String subject,
            Instant expiresAt) {}
}
