package uz.chustpop.antiuserbot.shared.domain;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/** Generates RFC 9562 time-ordered UUIDv7 identifiers. */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {}

    public static UUID generate(Clock clock) {
        long timestampMillis = clock.millis();
        byte[] randomBytes = new byte[10];
        RANDOM.nextBytes(randomBytes);

        long mostSigBits = (timestampMillis & 0xFFFF_FFFF_FFFFL) << 16;
        mostSigBits |= (0x7L << 12);
        mostSigBits |= ((randomBytes[0] & 0x0FL) << 8) | (randomBytes[1] & 0xFFL);

        long leastSigBits = 0L;
        for (int i = 2; i < 10; i++) {
            leastSigBits = (leastSigBits << 8) | (randomBytes[i] & 0xFFL);
        }
        leastSigBits &= 0x3FFF_FFFF_FFFF_FFFFL;
        leastSigBits |= 0x8000_0000_0000_0000L;

        return new UUID(mostSigBits, leastSigBits);
    }
}
