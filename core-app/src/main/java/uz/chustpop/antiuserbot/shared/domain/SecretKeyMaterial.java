package uz.chustpop.antiuserbot.shared.domain;

import java.util.Base64;

/**
 * Decodes Base64 key material and refuses weak keys instead of silently padding them.
 *
 * <p>Earlier versions zero-padded short keys to 32 bytes, which turned a typo in a secret into a
 * predictable key. Keys are now required to have at least {@link #MIN_KEY_BYTES} bytes of entropy.
 */
public final class SecretKeyMaterial {

    public static final int MIN_KEY_BYTES = 32;

    private SecretKeyMaterial() {}

    /** Decodes a Base64 (standard or URL-safe) key and requires at least 32 bytes. */
    public static byte[] decodeAtLeast32Bytes(String base64, String settingName) {
        byte[] raw = decode(base64, settingName);
        if (raw.length < MIN_KEY_BYTES) {
            throw new IllegalStateException(
                    settingName
                            + " must decode to at least "
                            + MIN_KEY_BYTES
                            + " bytes (got "
                            + raw.length
                            + "). Generate one with: openssl rand -base64 32");
        }
        return raw;
    }

    /** Decodes a Base64 key that must be exactly 32 bytes (AES-256). */
    public static byte[] decodeExactly32Bytes(String base64, String settingName) {
        byte[] raw = decode(base64, settingName);
        if (raw.length != MIN_KEY_BYTES) {
            throw new IllegalStateException(
                    settingName
                            + " must decode to exactly 32 bytes for AES-256 (got "
                            + raw.length
                            + "). Generate one with: openssl rand -base64 32");
        }
        return raw;
    }

    private static byte[] decode(String base64, String settingName) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(settingName + " is not configured");
        }
        String trimmed = base64.trim();
        try {
            return Base64.getDecoder().decode(trimmed);
        } catch (IllegalArgumentException standardFailure) {
            try {
                return Base64.getUrlDecoder().decode(trimmed);
            } catch (IllegalArgumentException urlFailure) {
                throw new IllegalStateException(settingName + " is not valid Base64");
            }
        }
    }
}
