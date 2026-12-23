package uz.chustpop.antiuserbot.shared.config;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.SecretKeyMaterial;

/**
 * Signs and verifies compact 46-byte Telegram callback_data tokens (within Telegram's 64-byte
 * limit). Format: '1' (1 byte) + actionCode (1 byte) + base64url(uuid 16 bytes -> 22 chars) +
 * base64url(hmac16 -> 22 chars).
 */
@Component
public class HmacCallbackTokenService implements CallbackTokenService {

    private static final char VERSION = '1';
    private static final int EXPECTED_LENGTH = 46;
    private static final int SIG_BYTES = 16;
    private static final int SIG_CHARS = 22;
    private static final char ADMIN_VERSION = '2';
    private static final int MAX_ADMIN_PAYLOAD = 40;

    private final SecretKey hmacKey;

    public HmacCallbackTokenService(AntiUserbotProperties properties) {
        byte[] raw =
                SecretKeyMaterial.decodeAtLeast32Bytes(
                        properties.security().callbackHmacKeyBase64(), "CALLBACK_HMAC_KEY_BASE64");
        this.hmacKey = new SecretKeySpec(raw, "HmacSHA256");
    }

    @Override
    public String sign(UUID alertId, CallbackAction action) {
        String idPart = encodeUuid(alertId);
        String payload = String.valueOf(VERSION) + action.code() + idPart;
        byte[] sig = computeTruncatedHmac(payload);
        String sigPart = Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        return payload + sigPart;
    }

    @Override
    public Optional<VerifiedCallback> verify(String callbackData) {
        if (callbackData == null || callbackData.length() != EXPECTED_LENGTH) {
            return Optional.empty();
        }
        if (callbackData.charAt(0) != VERSION) {
            return Optional.empty();
        }
        Optional<CallbackAction> actionOpt = CallbackAction.fromCode(callbackData.charAt(1));
        if (actionOpt.isEmpty()) {
            return Optional.empty();
        }
        String payload = callbackData.substring(0, 24);
        String providedSigPart = callbackData.substring(24);
        String expectedSigPart =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(computeTruncatedHmac(payload));
        if (!MessageDigest.isEqual(
                expectedSigPart.getBytes(StandardCharsets.UTF_8),
                providedSigPart.getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        try {
            UUID alertId = decodeUuid(callbackData.substring(2, 24));
            return Optional.of(new VerifiedCallback(alertId, actionOpt.get()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    @Override
    public String signAdminCallback(char action, String payload) {
        if (payload == null
                || payload.length() > MAX_ADMIN_PAYLOAD
                || !payload.matches("[A-Za-z0-9_:\\-]*")) {
            throw new IllegalArgumentException("Admin callback payload must be <= 40 safe chars");
        }
        String body = String.valueOf(ADMIN_VERSION) + action + payload;
        return body
                + Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(computeTruncatedHmac(body));
    }

    @Override
    public Optional<AdminCallback> verifyAdminCallback(String callbackData) {
        if (callbackData == null
                || callbackData.length() < 2 + SIG_CHARS
                || callbackData.length() > 64
                || callbackData.charAt(0) != ADMIN_VERSION) {
            return Optional.empty();
        }
        String body = callbackData.substring(0, callbackData.length() - SIG_CHARS);
        String provided = callbackData.substring(callbackData.length() - SIG_CHARS);
        String expected =
                Base64.getUrlEncoder().withoutPadding().encodeToString(computeTruncatedHmac(body));
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        return Optional.of(new AdminCallback(body.charAt(1), body.substring(2)));
    }

    private byte[] computeTruncatedHmac(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hmacKey);
            byte[] full = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            byte[] truncated = new byte[SIG_BYTES];
            System.arraycopy(full, 0, truncated, 0, SIG_BYTES);
            return truncated;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC computation failed", e);
        }
    }

    private static String encodeUuid(UUID uuid) {
        byte[] bytes =
                ByteBuffer.allocate(16)
                        .putLong(uuid.getMostSignificantBits())
                        .putLong(uuid.getLeastSignificantBits())
                        .array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static UUID decodeUuid(String encoded) {
        byte[] bytes = Base64.getUrlDecoder().decode(encoded);
        if (bytes.length != 16) {
            throw new IllegalArgumentException("Invalid UUID byte length");
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        return new UUID(buf.getLong(), buf.getLong());
    }
}
