package uz.chustpop.antiuserbot.classification.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;

public record ExtractedAdDetails(
        MessageType messageType,
        String route,
        Optional<String> normalizedPhone,
        Optional<Integer> passengerCount,
        Optional<String> timeWindow,
        long simhash,
        String normalizedTextForHash) {

    /**
     * SHA-256 of the normalized text (phones replaced by a marker). Two messages with the same key
     * are verbatim copies modulo case, script, spacing and punctuation; used by signal A3.
     */
    public byte[] exactCopyKey() {
        return sha256(normalizedTextForHash == null ? "" : normalizedTextForHash);
    }

    public static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
