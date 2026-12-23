package uz.chustpop.antiuserbot.classification.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Computes 64-bit SimHash over word unigrams and bigrams for fast near-duplicate ad detection. */
public final class SimHash64 {

    private static final long FNV_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    private SimHash64() {}

    public static long compute(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        List<String> tokens = tokenize(text);
        if (tokens.isEmpty()) {
            return 0L;
        }
        int[] bits = new int[64];
        for (int i = 0; i < tokens.size(); i++) {
            addFeature(bits, tokens.get(i), 2);
            if (i + 1 < tokens.size()) {
                addFeature(bits, tokens.get(i) + "_" + tokens.get(i + 1), 3);
            }
        }
        long fingerprint = 0L;
        for (int b = 0; b < 64; b++) {
            if (bits[b] > 0) {
                fingerprint |= (1L << b);
            }
        }
        return fingerprint;
    }

    public static double similarity(long a, long b) {
        if (a == 0L && b == 0L) {
            return 0.0;
        }
        int distance = Long.bitCount(a ^ b);
        return 1.0 - (distance / 64.0);
    }

    private static void addFeature(int[] bits, String feature, int weight) {
        long hash = fnv1a64(feature);
        for (int b = 0; b < 64; b++) {
            if (((hash >>> b) & 1L) == 1L) {
                bits[b] += weight;
            } else {
                bits[b] -= weight;
            }
        }
    }

    private static long fnv1a64(String input) {
        long hash = FNV_OFFSET_BASIS;
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            hash ^= (b & 0xffL);
            hash *= FNV_PRIME;
        }
        // Murmur3 finalizer avalanche to improve bit dispersion across 64 bits
        hash ^= (hash >>> 33);
        hash *= 0xff51afd7ed558ccdL;
        hash ^= (hash >>> 33);
        hash *= 0xc4ceb9fe1a85ec53L;
        hash ^= (hash >>> 33);
        return hash;
    }

    private static List<String> tokenize(String text) {
        String[] raw = text.split("\\s+");
        List<String> tokens = new ArrayList<>(raw.length);
        for (String token : raw) {
            if (!token.isBlank()) {
                tokens.add(token);
            }
        }
        return tokens;
    }
}
