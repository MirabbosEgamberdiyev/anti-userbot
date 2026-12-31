package uz.chustpop.antiuserbot.admin.adapter.in.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import uz.chustpop.antiuserbot.admin.application.port.out.RevokedJwtTokenRepository;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.SecretKeyMaterial;

@Configuration
public class SecurityConfig {

    /** Issuer of tokens minted by {@code POST /api/v1/auth/token} (bot one-time code login). */
    public static final String SELF_ISSUER = "anti-userbot";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AntiUserbotProperties properties)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(
                        headers ->
                                headers.contentSecurityPolicy(
                                                csp ->
                                                        csp.policyDirectives(
                                                                "default-src 'self'; script-src 'self'; "
                                                                        + "style-src 'self'; img-src 'self' data:; "
                                                                        + "connect-src 'self'; frame-ancestors 'none'; "
                                                                        + "base-uri 'none'; form-action 'self'"))
                                        .referrerPolicy(
                                                rp ->
                                                        rp.policy(
                                                                ReferrerPolicyHeaderWriter
                                                                        .ReferrerPolicy
                                                                        .NO_REFERRER))
                                        .permissionsPolicyHeader(
                                                pp ->
                                                        pp.policy(
                                                                "geolocation=(), camera=(),"
                                                                        + " microphone=(), payment=(),"
                                                                        + " usb=()")))
                .addFilterBefore(
                        new InternalSecretAuthFilter(properties.security().internalApiSecret()),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers("/telegram/webhook")
                                        .permitAll()
                                        .requestMatchers("/internal/v1/**")
                                        .permitAll()
                                        .requestMatchers(
                                                "/actuator/health",
                                                "/actuator/health/**",
                                                "/actuator/prometheus")
                                        .permitAll()
                                        .requestMatchers(
                                                "/v3/api-docs/**",
                                                "/swagger-ui/**",
                                                "/swagger-ui.html")
                                        .permitAll()
                                        .requestMatchers("/", "/admin", "/admin/**", "/error")
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/token")
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout")
                                        .authenticated()
                                        .requestMatchers("/api/v1/preferences/**")
                                        .authenticated()
                                        .requestMatchers("/api/v1/audit-log/**", "/api/v1/owner/**")
                                        .hasRole("OWNER")
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/v1/premium/requests/*/review")
                                        .hasRole("OWNER")
                                        .requestMatchers(
                                                HttpMethod.POST, "/api/v1/premium/subscriptions")
                                        .hasRole("OWNER")
                                        .requestMatchers(
                                                HttpMethod.PATCH,
                                                "/api/v1/premium/subscriptions/**")
                                        .hasRole("OWNER")
                                        .requestMatchers(
                                                HttpMethod.POST, "/api/v1/premium/requests")
                                        .hasAnyRole("OWNER", "ADMIN", "CLIENT_ADMIN")
                                        .requestMatchers(
                                                HttpMethod.GET, "/api/v1/chats/*/members/export")
                                        .hasAnyRole("OWNER", "ADMIN", "CLIENT_ADMIN")
                                        .requestMatchers(HttpMethod.GET, "/api/v1/settings/**")
                                        .hasAnyRole("OWNER", "ADMIN", "VIEWER")
                                        .requestMatchers("/api/v1/settings/**")
                                        .hasAnyRole("OWNER", "ADMIN")
                                        .requestMatchers(HttpMethod.GET, "/api/v1/**")
                                        .hasAnyRole(
                                                "OWNER",
                                                "ADMIN",
                                                "VIEWER",
                                                "CLIENT_ADMIN",
                                                "CLIENT_VIEWER")
                                        .requestMatchers("/api/v1/**")
                                        .hasAnyRole("OWNER", "ADMIN", "CLIENT_ADMIN")
                                        .anyRequest()
                                        .authenticated())
                .oauth2ResourceServer(
                        oauth2 ->
                                oauth2.jwt(
                                        jwt ->
                                                jwt.jwtAuthenticationConverter(
                                                        jwtAuthenticationConverter())));
        return http.build();
    }

    /**
     * Resolution order: JWK set URI (external IdP, optionally with issuer check), issuer URI (OIDC
     * discovery), then the shared HMAC secret (self-issued tokens from the bot login flow).
     */
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    JwtDecoder jwtDecoder(
            AntiUserbotProperties properties,
            RevokedJwtTokenRepository revokedJwtTokenRepository,
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri:}") String jwkSetUri,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String issuerUri) {
        OAuth2TokenValidator<Jwt> revocationValidator =
                jwt -> {
                    String jti = jwt.getId();
                    if (jti != null && !jti.isBlank() && revokedJwtTokenRepository.isRevoked(jti)) {
                        return OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "Session has been revoked", null));
                    }
                    return OAuth2TokenValidatorResult.success();
                };
        boolean hasIssuer = issuerUri != null && !issuerUri.isBlank();
        if (jwkSetUri != null && !jwkSetUri.isBlank()) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
            OAuth2TokenValidator<Jwt> base =
                    hasIssuer
                            ? JwtValidators.createDefaultWithIssuer(issuerUri)
                            : JwtValidators.createDefault();
            decoder.setJwtValidator(
                    new DelegatingOAuth2TokenValidator<>(base, revocationValidator));
            return decoder;
        }
        if (hasIssuer) {
            JwtDecoder raw = JwtDecoders.fromIssuerLocation(issuerUri);
            if (raw instanceof NimbusJwtDecoder nimbus) {
                nimbus.setJwtValidator(
                        new DelegatingOAuth2TokenValidator<>(
                                JwtValidators.createDefaultWithIssuer(issuerUri),
                                revocationValidator));
            }
            return raw;
        }
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withSecretKey(hmacKey(properties))
                        .macAlgorithm(MacAlgorithm.HS256)
                        .build();
        // Self-issued tokens must carry our issuer and must not be revoked.
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        JwtValidators.createDefaultWithIssuer(SELF_ISSUER), revocationValidator));
        return decoder;
    }

    /** Encoder for self-issued admin tokens; only available when the HMAC secret is set. */
    @Bean
    @ConditionalOnMissingBean(JwtEncoder.class)
    JwtEncoder jwtEncoder(AntiUserbotProperties properties) {
        String secret = properties.security().jwtHmacSecretBase64();
        if (secret == null || secret.isBlank()) {
            return parameters -> {
                throw new IllegalStateException(
                        "Bot login tokens need anti-userbot.security.jwt-hmac-secret-base64");
            };
        }
        return new NimbusJwtEncoder(new ImmutableSecret<>(hmacKey(properties)));
    }

    private static SecretKey hmacKey(AntiUserbotProperties properties) {
        String hmacSecretB64 = properties.security().jwtHmacSecretBase64();
        if (hmacSecretB64 == null || hmacSecretB64.isBlank()) {
            throw new IllegalStateException(
                    "JWT decoder requires spring.security.oauth2.resourceserver.jwt.jwk-set-uri, "
                            + "issuer-uri, or anti-userbot.security.jwt-hmac-secret-base64");
        }
        byte[] keyBytes =
                SecretKeyMaterial.decodeAtLeast32Bytes(hmacSecretB64, "JWT_HMAC_SECRET_BASE64");
        return new SecretKeySpec(keyBytes, "HmacSHA256");
    }

    private static Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::extractRoles);
        return converter;
    }

    static Collection<GrantedAuthority> extractRoles(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        Object rolesObj = jwt.getClaims().get("roles");
        if (rolesObj instanceof Collection<?> roles) {
            roles.stream()
                    .map(Object::toString)
                    .map(SecurityConfig::toAuthority)
                    .filter(a -> !authorities.contains(a))
                    .forEach(authorities::add);
        }
        String singleRole = jwt.getClaimAsString("role");
        if (singleRole != null && !singleRole.isBlank()) {
            GrantedAuthority authority = toAuthority(singleRole);
            if (!authorities.contains(authority)) {
                authorities.add(authority);
            }
        }
        return authorities;
    }

    private static GrantedAuthority toAuthority(String role) {
        String trimmed = role.trim();
        return new SimpleGrantedAuthority(
                trimmed.startsWith("ROLE_") ? trimmed : "ROLE_" + trimmed.toUpperCase(Locale.ROOT));
    }
}
