package uz.chustpop.antiuserbot.classification.application.port.in;

import java.util.Optional;

public interface ClassifyTextQueryPort {

    TextAnalysis analyzeWithoutPersisting(String rawText);

    double simhashSimilarity(long left, long right);

    /**
     * @param textTokens words in the normalized text without phone numbers; short texts ("odam bor
     *     1 kishi chustdan toshkentga") are generic and many different passengers post them
     */
    record TextAnalysis(
            String messageType,
            String maskedText,
            String route,
            Optional<byte[]> phoneHmac,
            long simhash,
            byte[] normalizedTextHash,
            int textTokens) {

        public TextAnalysis(
                String messageType,
                String maskedText,
                String route,
                Optional<byte[]> phoneHmac,
                long simhash,
                byte[] normalizedTextHash) {
            this(messageType, maskedText, route, phoneHmac, simhash, normalizedTextHash, 0);
        }

        public boolean isPassengerAvailable() {
            return "PASSENGER_AVAILABLE".equals(messageType);
        }
    }
}
