package uz.chustpop.antiuserbot.admin.adapter.in.security;

import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Reads the acting admin's identity from a validated JWT for audit entries. */
public final class JwtPrincipalClaims {

    private static final List<String> ROLE_ORDER =
            List.of("OWNER", "ADMIN", "CLIENT_ADMIN", "CLIENT_VIEWER", "VIEWER");

    private JwtPrincipalClaims() {}

    /** Highest role granted by {@code roles} or {@code role}; {@code fallback} if none. */
    public static String highestRole(Jwt jwt, String fallback) {
        if (jwt == null) {
            return fallback;
        }
        List<String> granted =
                SecurityConfig.extractRoles(jwt).stream()
                        .map(GrantedAuthority::getAuthority)
                        .map(a -> a.substring("ROLE_".length()))
                        .toList();
        return ROLE_ORDER.stream().filter(granted::contains).findFirst().orElse(fallback);
    }

    /**
     * The {@code telegram_user_id} claim of tokens issued by /web_login; {@code null} if absent.
     */
    public static Long telegramUserId(Jwt jwt) {
        if (jwt == null) {
            return null;
        }
        Object claim = jwt.getClaims().get("telegram_user_id");
        if (claim instanceof Number number) {
            return number.longValue();
        }
        if (claim instanceof String str && !str.isBlank()) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public static String actorName(Jwt jwt, String fallback) {
        return jwt != null && jwt.getSubject() != null ? jwt.getSubject() : fallback;
    }
}
