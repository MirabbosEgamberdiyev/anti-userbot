package uz.chustpop.antiuserbot.classification.application.usecase;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.classification.application.port.in.AdFingerprintQueryPort;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyGroupMessageUseCase;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyTextQueryPort;
import uz.chustpop.antiuserbot.classification.application.port.out.AdFingerprintRepository;
import uz.chustpop.antiuserbot.classification.application.port.out.AdFingerprintRepository.NewAdFingerprint;
import uz.chustpop.antiuserbot.classification.application.port.out.ClassificationMetrics;
import uz.chustpop.antiuserbot.classification.application.port.out.PhoneCryptoPort;
import uz.chustpop.antiuserbot.classification.domain.AdCardParser;
import uz.chustpop.antiuserbot.classification.domain.AdCardParser.ParsedAdCard;
import uz.chustpop.antiuserbot.classification.domain.ClassifierLexicon;
import uz.chustpop.antiuserbot.classification.domain.ExtractedAdDetails;
import uz.chustpop.antiuserbot.classification.domain.MessageClassifier;
import uz.chustpop.antiuserbot.classification.domain.MessageType;
import uz.chustpop.antiuserbot.classification.domain.PhoneExtractor;
import uz.chustpop.antiuserbot.classification.domain.SimHash64;
import uz.chustpop.antiuserbot.classification.domain.WatchlistTextMatcher;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.PiiRedactor;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class ClassificationService
        implements ClassifyGroupMessageUseCase, ClassifyTextQueryPort, AdFingerprintQueryPort {

    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");

    private final MessageClassifier classifier;
    private final AdFingerprintRepository fingerprintRepository;
    private final PhoneCryptoPort phoneCrypto;
    private final ClassificationMetrics metrics;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final Clock clock;

    public ClassificationService(
            AdFingerprintRepository fingerprintRepository,
            PhoneCryptoPort phoneCrypto,
            ClassificationMetrics metrics,
            AntiUserbotProperties properties,
            MonitoredGroupProvider monitoredGroupProvider,
            Clock clock) {
        this.classifier = new MessageClassifier(lexiconFrom(properties));
        this.fingerprintRepository = fingerprintRepository;
        this.phoneCrypto = phoneCrypto;
        this.metrics = metrics;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ClassificationOutcome classifyAndPersistFingerprint(
            ClassifyGroupMessageCommand command) {
        ExtractedAdDetails details = classifier.classify(command.rawText());
        String maskedText = PiiRedactor.maskPhones(command.rawText());
        Optional<byte[]> phoneHmac = details.normalizedPhone().map(phoneCrypto::hmac);

        if (details.messageType() == MessageType.PASSENGER_AVAILABLE) {
            byte[] encryptedPhone =
                    details.normalizedPhone().map(phoneCrypto::encrypt).orElse(null);
            NewAdFingerprint fingerprint =
                    new NewAdFingerprint(
                            UuidV7.generate(clock),
                            command.groupMessageId(),
                            command.memberId(),
                            command.telegramUserId(),
                            details.route(),
                            command.sentAt().atZone(TASHKENT_ZONE).toLocalDate(),
                            details.passengerCount().orElse(null),
                            details.timeWindow().orElse(null),
                            encryptedPhone,
                            phoneHmac.orElse(null),
                            details.simhash(),
                            sha256(details.normalizedTextForHash()),
                            command.sentAt(),
                            clock.instant());
            fingerprintRepository.saveIfAbsent(fingerprint);
        }

        metrics.recordClassified(details.messageType());
        return new ClassificationOutcome(
                details.messageType().name(),
                maskedText,
                details.route(),
                phoneHmac,
                details.simhash());
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdFingerprintCandidate> findRecentCandidates(
            Optional<byte[]> phoneHmac,
            String route,
            long simhash,
            byte[] normalizedTextHash,
            int maxHammingDistance,
            Instant windowStart,
            Instant windowEnd) {
        return fingerprintRepository.findCandidates(
                monitoredGroupProvider.monitoredGroupId(),
                monitoredGroupProvider.formerChatId(),
                phoneHmac,
                route,
                simhash,
                normalizedTextHash,
                maxHammingDistance,
                windowStart,
                windowEnd);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findAwaitingExternalCheck(Instant savedBefore, int limit) {
        return fingerprintRepository.findAwaitingExternalCheck(savedBefore, limit);
    }

    @Override
    @Transactional
    public Optional<AdFingerprintCandidate> claimExternalCheck(UUID fingerprintId) {
        return fingerprintRepository.claimExternalCheck(fingerprintId);
    }

    @Override
    public TextAnalysis analyzeWithoutPersisting(String rawText) {
        ExtractedAdDetails details = classifier.classify(rawText);
        String maskedText = PiiRedactor.maskPhones(rawText);
        Optional<byte[]> phoneHmac = details.normalizedPhone().map(phoneCrypto::hmac);
        return new TextAnalysis(
                details.messageType().name(),
                maskedText,
                details.route(),
                phoneHmac,
                details.simhash(),
                details.exactCopyKey(),
                countTokens(details.normalizedTextForHash()));
    }

    private static int countTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return text.trim().split("\\s+").length;
    }

    @Override
    public double simhashSimilarity(long left, long right) {
        return SimHash64.similarity(left, right);
    }

    @Override
    public ParsedCardView parseCard(String rawText) {
        ParsedAdCard card = AdCardParser.parse(rawText);
        return new ParsedCardView(
                card.cardDetected(),
                card.sourceBacklinkChat(),
                card.sourceBacklinkMessageId(),
                card.extractedSenderTelegramId(),
                card.extractedSenderUsername(),
                card.extractedSourceTitle(),
                card.extractedPhone(),
                card.extractedBodyText(),
                card.extractedCanaryCode());
    }

    @Override
    public boolean matchesWatchlist(String patternType, String patternValue, String text) {
        return WatchlistTextMatcher.matches(patternType, patternValue, text);
    }

    @Override
    public byte[] encryptPhone(String e164Phone) {
        return phoneCrypto.encrypt(e164Phone);
    }

    @Override
    public Optional<byte[]> hmacPhone(String rawPhoneOrText) {
        return extractPhoneE164(rawPhoneOrText).map(phoneCrypto::hmac);
    }

    @Override
    public Optional<String> extractPhoneE164(String rawPhoneOrText) {
        if (rawPhoneOrText == null || rawPhoneOrText.isBlank()) {
            return Optional.empty();
        }
        return PhoneExtractor.extractE164(rawPhoneOrText);
    }

    /**
     * Built-in Uzbek/Russian vocabulary plus additions from {@code anti-userbot.classification}.
     */
    static ClassifierLexicon lexiconFrom(AntiUserbotProperties properties) {
        AntiUserbotProperties.ClassificationProperties c = properties.classification();
        return ClassifierLexicon.defaults()
                .mergedWith(
                        new ClassifierLexicon(
                                c.cityAliases(),
                                c.extraPassengerKeywords(),
                                c.extraDriverKeywords(),
                                c.extraParcelKeywords()));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
