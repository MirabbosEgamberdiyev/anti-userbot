package uz.chustpop.antiuserbot.externalsource.application.usecase;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.classification.application.port.in.AdFingerprintQueryPort;
import uz.chustpop.antiuserbot.classification.application.port.in.AdFingerprintQueryPort.AdFingerprintCandidate;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyTextQueryPort;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyTextQueryPort.TextAnalysis;
import uz.chustpop.antiuserbot.externalsource.application.port.in.IngestExternalMessageUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalMessageRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalMessageRepository.NewExternalMessage;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalMessageRepository.StoredContent;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceEventPublisher;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceMetrics;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.LeakMatchRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.LeakMatchRepository.NewLeakMatch;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSource;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceStatus;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class IngestExternalMessageService implements IngestExternalMessageUseCase {

    /** Words an ad text needs, without phones, before the text alone identifies the ad. */
    static final int MIN_DISTINCTIVE_TOKENS = 10;

    private final ExternalSourceRepository sourceRepository;
    private final ExternalMessageRepository messageRepository;
    private final LeakMatchRepository leakMatchRepository;
    private final ClassifyTextQueryPort classifyTextQueryPort;
    private final AdFingerprintQueryPort fingerprintQueryPort;
    private final MemberQueryPort memberQueryPort;
    private final DetectionSettingsProvider settingsProvider;
    private final ExternalSourceEventPublisher eventPublisher;
    private final ExternalSourceMetrics metrics;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final Clock clock;

    public IngestExternalMessageService(
            ExternalSourceRepository sourceRepository,
            ExternalMessageRepository messageRepository,
            LeakMatchRepository leakMatchRepository,
            ClassifyTextQueryPort classifyTextQueryPort,
            AdFingerprintQueryPort fingerprintQueryPort,
            MemberQueryPort memberQueryPort,
            DetectionSettingsProvider settingsProvider,
            ExternalSourceEventPublisher eventPublisher,
            ExternalSourceMetrics metrics,
            MonitoredGroupProvider monitoredGroupProvider,
            Clock clock) {
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.sourceRepository = sourceRepository;
        this.messageRepository = messageRepository;
        this.leakMatchRepository = leakMatchRepository;
        this.classifyTextQueryPort = classifyTextQueryPort;
        this.fingerprintQueryPort = fingerprintQueryPort;
        this.memberQueryPort = memberQueryPort;
        this.settingsProvider = settingsProvider;
        this.eventPublisher = eventPublisher;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    @Transactional
    public IngestResult ingest(IngestExternalMessageCommand command) {
        Optional<ExternalSource> sourceOpt =
                sourceRepository.findByTelegramChatId(command.sourceChatId());
        if (sourceOpt.isEmpty() || sourceOpt.get().status() != ExternalSourceStatus.ACTIVE) {
            return new IngestResult(false, false, 0);
        }
        ExternalSource source = sourceOpt.get();
        Instant now = clock.instant();
        Instant publishedAt = command.publishedAt() != null ? command.publishedAt() : now;
        TextAnalysis analysis = classifyTextQueryPort.analyzeWithoutPersisting(command.rawText());

        NewExternalMessage newMessage =
                new NewExternalMessage(
                        UuidV7.generate(clock),
                        source.id(),
                        command.sourceChatId(),
                        command.messageId(),
                        command.externalAuthorId(),
                        command.externalAuthorUsername(),
                        command.messageLink(),
                        analysis.messageType(),
                        analysis.maskedText(),
                        analysis.route(),
                        analysis.phoneHmac().orElse(null),
                        analysis.simhash(),
                        analysis.normalizedTextHash(),
                        command.forwardOriginUserId(),
                        command.forwardOriginChatId(),
                        publishedAt,
                        now);
        Optional<UUID> insertedMessageId = messageRepository.insertIfAbsent(newMessage);

        if (insertedMessageId.isEmpty()) {
            if (!command.edited()) {
                return new IngestResult(true, true, 0);
            }
            // Edited in the source chat: re-analyse; leak matches stay idempotent per pair.
            publishedAt = contentSince(command, analysis, publishedAt);
            insertedMessageId = messageRepository.updateEditedContent(newMessage);
            if (insertedMessageId.isEmpty()) {
                return new IngestResult(true, true, 0);
            }
        }
        if (!analysis.isPassengerAvailable()) {
            return new IngestResult(true, false, 0);
        }

        int matches =
                matchAgainstFingerprints(
                        source, insertedMessageId.get(), command, analysis, publishedAt, now);
        return new IngestResult(true, false, matches);
    }

    /**
     * When the edit left the ad itself unchanged, its text has been there since the message was
     * published; only a replaced text appeared at the time of the edit.
     */
    private Instant contentSince(
            IngestExternalMessageCommand command, TextAnalysis analysis, Instant editedAt) {
        return messageRepository
                .findContent(command.sourceChatId(), command.messageId())
                .filter(before -> isSameAd(before, analysis))
                .map(StoredContent::publishedAt)
                .orElse(editedAt);
    }

    private boolean isSameAd(StoredContent before, TextAnalysis after) {
        if (before.normalizedTextHash() != null
                && after.normalizedTextHash() != null
                && MessageDigest.isEqual(before.normalizedTextHash(), after.normalizedTextHash())) {
            return true;
        }
        return Objects.equals(before.route(), after.route())
                && classifyTextQueryPort.simhashSimilarity(before.simhash(), after.simhash())
                        >= settingsProvider.currentThresholds().simhashMinSimilarity();
    }

    private int matchAgainstFingerprints(
            ExternalSource source,
            UUID externalMessageId,
            IngestExternalMessageCommand command,
            TextAnalysis analysis,
            Instant publishedAt,
            Instant now) {
        DetectionThresholds settings = settingsProvider.currentThresholds();
        Instant windowStart = publishedAt.minus(Duration.ofHours(settings.matchWindowHours()));
        int maxHammingDistance =
                (int) Math.floor((1.0 - settings.simhashMinSimilarity()) * 64.0 + 1e-9);
        List<AdFingerprintCandidate> candidates =
                fingerprintQueryPort.findRecentCandidates(
                        analysis.phoneHmac(),
                        analysis.route(),
                        analysis.simhash(),
                        analysis.normalizedTextHash(),
                        maxHammingDistance,
                        windowStart,
                        publishedAt);

        AdFingerprintCandidate bestCandidate = null;
        MatchCheck bestCheck = MatchCheck.noMatch();
        for (AdFingerprintCandidate candidate : candidates) {
            if (isSelfRepost(candidate, command.externalAuthorId())) {
                continue;
            }
            MatchCheck check =
                    evaluateCandidate(analysis, candidate, command, publishedAt, settings);
            if (!check.matched()) {
                continue;
            }
            if (bestCandidate == null
                    || isBetterMatch(check, candidate, bestCheck, bestCandidate)) {
                bestCandidate = candidate;
                bestCheck = check;
            }
        }
        if (bestCandidate == null) {
            return 0;
        }
        recordMatch(
                source,
                externalMessageId,
                command,
                bestCandidate,
                bestCheck,
                settings,
                publishedAt,
                now);
        return 1;
    }

    private static boolean isBetterMatch(
            MatchCheck nextCheck,
            AdFingerprintCandidate nextCandidate,
            MatchCheck currentBestCheck,
            AdFingerprintCandidate currentBestCandidate) {
        if (nextCheck.exactCopy() != currentBestCheck.exactCopy()) {
            return nextCheck.exactCopy();
        }
        if (nextCheck.phoneMatched() != currentBestCheck.phoneMatched()) {
            return nextCheck.phoneMatched();
        }
        int simCmp = Double.compare(nextCheck.similarity(), currentBestCheck.similarity());
        if (simCmp != 0) {
            return simCmp > 0;
        }
        return nextCandidate
                .groupMessageSentAt()
                .isAfter(currentBestCandidate.groupMessageSentAt());
    }

    private static boolean isSelfRepost(AdFingerprintCandidate candidate, Long externalAuthorId) {
        return candidate.telegramUserId() != null
                && externalAuthorId != null
                && candidate.telegramUserId().equals(externalAuthorId);
    }

    private MatchCheck evaluateCandidate(
            TextAnalysis analysis,
            AdFingerprintCandidate candidate,
            IngestExternalMessageCommand command,
            Instant publishedAt,
            DetectionThresholds settings) {
        long delaySeconds =
                Duration.between(candidate.groupMessageSentAt(), publishedAt).getSeconds();
        if (delaySeconds < 0) {
            return MatchCheck.noMatch();
        }
        double sim =
                classifyTextQueryPort.simhashSimilarity(analysis.simhash(), candidate.simhash());
        boolean phoneMatched =
                analysis.phoneHmac().isPresent()
                        && candidate.phoneHmac() != null
                        && MessageDigest.isEqual(analysis.phoneHmac().get(), candidate.phoneHmac());
        boolean routeMatched =
                !"UNKNOWN".equals(analysis.route()) && analysis.route().equals(candidate.route());

        boolean exactCopy =
                analysis.normalizedTextHash() != null
                        && candidate.normalizedTextHash() != null
                        && MessageDigest.isEqual(
                                analysis.normalizedTextHash(), candidate.normalizedTextHash());
        boolean forwardedOriginal = isForwardOf(command, candidate);

        boolean simMatched = sim >= settings.simhashMinSimilarity();
        boolean phoneAndRouteMatched = phoneMatched && routeMatched;
        if (!simMatched && !phoneAndRouteMatched && !exactCopy && !forwardedOriginal) {
            return MatchCheck.noMatch();
        }
        // Phones are removed before hashing, so two different passengers posting the same short,
        // generic ad ("odam bor 1 kishi chustdan toshkentga") with their own numbers would look
        // like a copy. When both ads carry different phones only a forward, or a verbatim copy of
        // a long (distinctive) text, still counts.
        boolean phoneConflict =
                analysis.phoneHmac().isPresent() && candidate.phoneHmac() != null && !phoneMatched;
        if (phoneConflict
                && !forwardedOriginal
                && !(exactCopy && analysis.textTokens() >= MIN_DISTINCTIVE_TOKENS)) {
            return MatchCheck.noMatch();
        }
        // The same short text without a common phone says nothing about who wrote it: any two
        // passengers can post it hours apart. It counts only when it was re-published faster than
        // a coincidence explains.
        boolean identifiesTheAd =
                forwardedOriginal
                        || phoneMatched
                        || analysis.textTokens() >= MIN_DISTINCTIVE_TOKENS;
        if (!identifiesTheAd && delaySeconds > settings.a2MaxDelaySeconds()) {
            return MatchCheck.noMatch();
        }
        String reason;
        if (forwardedOriginal) {
            reason = "FORWARD";
        } else if (exactCopy) {
            reason = "EXACT_COPY";
        } else if (phoneAndRouteMatched && simMatched) {
            reason = "PHONE_ROUTE_AND_SIMHASH";
        } else {
            reason = phoneAndRouteMatched ? "PHONE_AND_ROUTE" : "SIMHASH";
        }
        return new MatchCheck(
                true,
                sim,
                phoneMatched,
                routeMatched,
                delaySeconds,
                reason,
                exactCopy,
                forwardedOriginal);
    }

    /** The external message is a Telegram forward of the original group ad. */
    private boolean isForwardOf(
            IngestExternalMessageCommand command, AdFingerprintCandidate candidate) {
        if (command.forwardOriginUserId() != null
                && candidate.telegramUserId() != null
                && command.forwardOriginUserId().equals(candidate.telegramUserId())) {
            return true;
        }
        return command.forwardOriginChatId() != null
                && monitoredGroupProvider.isMonitored(command.forwardOriginChatId());
    }

    private void recordMatch(
            ExternalSource source,
            UUID externalMessageId,
            IngestExternalMessageCommand command,
            AdFingerprintCandidate candidate,
            MatchCheck check,
            DetectionThresholds settings,
            Instant publishedAt,
            Instant now) {
        Optional<MemberSnapshot> authorMember =
                command.externalAuthorId() != null
                        ? memberQueryPort.checkAndSyncGroupMembership(
                                command.externalAuthorId(), command.externalAuthorUsername())
                        : Optional.empty();
        boolean authorInGroup = authorMember.map(MemberSnapshot::activeInGroup).orElse(false);

        UUID leakMatchId = UuidV7.generate(clock);
        boolean inserted =
                leakMatchRepository.insertIfAbsent(
                        new NewLeakMatch(
                                leakMatchId,
                                externalMessageId,
                                candidate.groupMessageId(),
                                source.id(),
                                candidate.memberId(),
                                candidate.telegramUserId(),
                                command.externalAuthorId(),
                                command.externalAuthorUsername(),
                                authorInGroup,
                                check.similarity(),
                                check.phoneMatched(),
                                check.routeMatched(),
                                check.delaySeconds(),
                                check.reason(),
                                check.exactCopy(),
                                check.forwardedOriginal(),
                                now));
        if (!inserted) {
            return;
        }
        metrics.recordLeakMatch();

        long fastCopyCount =
                leakMatchRepository.countFastCopiesForSourceSince(
                        source.id(), settings.a2MaxDelaySeconds(), now.minus(Duration.ofHours(24)));
        boolean a2Triggered = fastCopyCount >= settings.a2MinCountIn24h();

        String originalAuthorName = resolveOriginalAuthorName(candidate.memberId());
        eventPublisher.publishLeakDetected(
                new LeakDetectedEvent(
                        leakMatchId,
                        source.id(),
                        source.title(),
                        source.username(),
                        externalMessageId,
                        command.messageLink(),
                        command.externalAuthorId(),
                        command.externalAuthorUsername(),
                        authorMember.map(MemberSnapshot::id).orElse(null),
                        authorInGroup,
                        candidate.memberId(),
                        candidate.telegramUserId(),
                        originalAuthorName,
                        candidate.groupMessageSentAt(),
                        publishedAt,
                        check.delaySeconds(),
                        check.similarity(),
                        check.phoneMatched(),
                        check.routeMatched(),
                        a2Triggered,
                        fastCopyCount,
                        check.exactCopy(),
                        check.forwardedOriginal()));
    }

    private String resolveOriginalAuthorName(UUID originalMemberId) {
        if (originalMemberId == null) {
            return "Guruh a'zosi";
        }
        return memberQueryPort
                .findById(originalMemberId)
                .map(
                        m ->
                                m.firstName() != null && !m.firstName().isBlank()
                                        ? m.firstName()
                                        : (m.currentUsername() != null
                                                ? "@" + m.currentUsername()
                                                : "Guruh a'zosi"))
                .orElse("Guruh a'zosi");
    }

    private record MatchCheck(
            boolean matched,
            double similarity,
            boolean phoneMatched,
            boolean routeMatched,
            long delaySeconds,
            String reason,
            boolean exactCopy,
            boolean forwardedOriginal) {
        static MatchCheck noMatch() {
            return new MatchCheck(false, 0.0, false, false, 0L, "", false, false);
        }
    }
}
