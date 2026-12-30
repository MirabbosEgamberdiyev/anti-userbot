package uz.chustpop.antiuserbot.classification.application.port.in;

import java.util.Optional;

public interface ClassifyTextQueryPort {

    TextAnalysis analyzeWithoutPersisting(String rawText);

    double simhashSimilarity(long left, long right);

    default ParsedCardView parseCard(String rawText) {
        return new ParsedCardView(false, null, null, null, null, null, null, rawText, null);
    }

    default boolean matchesWatchlist(String patternType, String patternValue, String text) {
        return false;
    }

    default byte[] encryptPhone(String e164Phone) {
        throw new UnsupportedOperationException("encryptPhone not implemented");
    }

    default Optional<byte[]> hmacPhone(String rawPhoneOrText) {
        return Optional.empty();
    }

    default Optional<String> extractPhoneE164(String rawPhoneOrText) {
        return Optional.empty();
    }

    record ParsedCardView(
            boolean cardDetected,
            String sourceBacklinkChat,
            Long sourceBacklinkMessageId,
            Long extractedSenderTelegramId,
            String extractedSenderUsername,
            String extractedSourceTitle,
            String extractedPhone,
            String extractedBodyText,
            String extractedCanaryCode) {}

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
