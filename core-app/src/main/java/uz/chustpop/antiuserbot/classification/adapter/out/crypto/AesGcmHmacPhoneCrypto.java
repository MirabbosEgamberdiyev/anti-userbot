package uz.chustpop.antiuserbot.classification.adapter.out.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.classification.application.port.out.PhoneCryptoPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.SecretKeyMaterial;

@Component
public class AesGcmHmacPhoneCrypto implements PhoneCryptoPort {

    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private final SecretKey aesKey;
    private final SecretKey hmacKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmHmacPhoneCrypto(AntiUserbotProperties properties) {
        byte[] rawAes =
                SecretKeyMaterial.decodeExactly32Bytes(
                        properties.security().phoneEncryptionKeyBase64(),
                        "PHONE_ENCRYPTION_KEY_BASE64");
        byte[] rawHmac =
                SecretKeyMaterial.decodeAtLeast32Bytes(
                        properties.security().phoneHmacKeyBase64(), "PHONE_HMAC_KEY_BASE64");
        this.aesKey = new SecretKeySpec(rawAes, "AES");
        this.hmacKey = new SecretKeySpec(rawHmac, "HmacSHA256");
    }

    @Override
    public byte[] encrypt(String e164Phone) {
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(e164Phone.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(iv.length + ciphertext.length)
                    .put(iv)
                    .put(ciphertext)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to encrypt phone number", e);
        }
    }

    @Override
    public byte[] hmac(String e164Phone) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hmacKey);
            return mac.doFinal(e164Phone.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute phone HMAC", e);
        }
    }
}
