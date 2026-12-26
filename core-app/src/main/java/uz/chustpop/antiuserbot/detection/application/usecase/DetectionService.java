package uz.chustpop.antiuserbot.detection.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.detection.application.port.out.DetectionEventPublisher;
import uz.chustpop.antiuserbot.detection.application.port.out.EvidenceRepository;
import uz.chustpop.antiuserbot.detection.application.port.out.EvidenceRepository.NewEvidence;
import uz.chustpop.antiuserbot.detection.application.port.out.EvidenceRepository.StoredEvidence;
import uz.chustpop.antiuserbot.detection.application.port.out.RiskAssessmentRepository;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.EvidenceItem;
import uz.chustpop.antiuserbot.detection.domain.RiskDecisionEngine.RiskEvaluationOutcome;
import uz.chustpop.antiuserbot.detection.domain.RiskLevel;
import uz.chustpop.antiuserbot.detection.domain.SignalCode;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.LeakSignalInput;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalEvaluationContext;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator.SignalFinding;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent.EvidenceLine;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;
import uz.chustpop.antiuserbot.shared.domain.WhitelistLookup;

@Service
public class DetectionService {

    private static final Logger log = LoggerFactory.getLogger(DetectionService.class);

    private final List<SignalEvaluator> signalEvaluators;
    private final EvidenceRepository evidenceRepository;
    private final RiskAssessmentRepository riskRepository;
    private final MemberQueryPort memberQueryPort;
    private final WhitelistLookup whitelistLookup;
    private final DetectionSettingsProvider settingsProvider;
    private final DetectionEventPublisher eventPublisher;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public DetectionService(
            List<SignalEvaluator> signalEvaluators,
            EvidenceRepository evidenceRepository,
            RiskAssessmentRepository riskRepository,
            MemberQueryPort memberQueryPort,
            WhitelistLookup whitelistLookup,
            DetectionSettingsProvider settingsProvider,
            DetectionEventPublisher eventPublisher,
            AntiUserbotProperties properties,
            Clock clock) {
        this.signalEvaluators = signalEvaluators;
        this.evidenceRepository = evidenceRepository;
        this.riskRepository = riskRepository;
        this.memberQueryPort = memberQueryPort;
        this.whitelistLookup = whitelistLookup;
        this.settingsProvider = settingsProvider;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public void handleMemberActivity(MemberActivityRecordedEvent event) {
        Instant now = clock.instant();
        DetectionThresholds settings = settingsProvider.currentThresholds();
        long recentJoiners =
                event.joinEvent()
                        ? memberQueryPort.countRecentJoinersSince(
                                now.minus(Duration.ofMinutes(settings.b1JoinWindowMinutes())))
                        : 0L;

        SignalEvaluationContext ctx =
                new SignalEvaluationContext(
                        event.memberId(),
                        event.telegramUserId(),
                        event.username(),
                        event.firstName(),
                        event.lastName(),
                        event.bio(),
                        event.hasProfilePhoto(),
                        event.joinedAt(),
                        event.joinEvent(),
                        recentJoiners,
                        settings.b1MinWaveSize(),
                        settings.c2RecentJoinHours(),
                        null,
                        0L,
                        now);

        evaluateAndPersist(event.memberId(), event.telegramUserId(), ctx, now);
    }

    @Transactional
    public void handleLeakDetected(LeakDetectedEvent event) {
        if (!event.externalAuthorInGroup() || event.externalAuthorMemberId() == null) {
            return;
        }
        Optional<MemberSnapshot> memberOpt =
                memberQueryPort.findById(event.externalAuthorMemberId());
        if (memberOpt.isEmpty()) {
            return;
        }
        MemberSnapshot member = memberOpt.get();
        Instant now = clock.instant();
        DetectionThresholds settings = settingsProvider.currentThresholds();

        // Distinct sources including the current one (a repeat leak to the same source must not
        // count twice, otherwise B2 fires for a single source).
        long distinctSourcesEstimate =
                evidenceRepository.countDistinctLeakSourcesForMember(
                        member.id(),
                        event.externalSourceId(),
                        latest(clearedAt(member.id()), relevantSince(now)));

        LeakSignalInput leakInput =
                new LeakSignalInput(
                        event.leakMatchId(),
                        event.externalSourceId(),
                        event.sourceTitle(),
                        event.sourceUsername(),
                        event.externalMessageLink(),
                        event.originalAuthorName(),
                        event.originalSentAt(),
                        event.externalPublishedAt(),
                        event.delaySeconds(),
                        event.similarityScore(),
                        event.phoneMatched(),
                        event.routeMatched(),
                        event.a2TriggeredForSource(),
                        event.a2CountIn24h(),
                        event.exactCopy(),
                        event.forwardedOriginal(),
                        settings.a3MaxDelaySeconds());

        SignalEvaluationContext ctx =
                new SignalEvaluationContext(
                        member.id(),
                        member.telegramUserId(),
                        member.currentUsername(),
                        member.firstName(),
                        member.lastName(),
                        member.bio(),
                        member.hasProfilePhoto(),
                        member.joinedAt(),
                        false,
                        0L,
                        settings.b1MinWaveSize(),
                        settings.c2RecentJoinHours(),
                        leakInput,
                        distinctSourcesEstimate,
                        now);

        evaluateAndPersist(member.id(), member.telegramUserId(), ctx, now);
    }

    @Transactional(readOnly = true)
    public List<UUID> findElevatedMembers() {
        return riskRepository.findElevatedMembers();
    }

    /**
     * Evidence ages and gets dismissed without any new activity, so an elevated level is judged
     * again from time to time. Only the stored level changes; nobody is notified.
     */
    @Transactional
    public void reassess(UUID memberId) {
        Instant now = clock.instant();
        riskRepository.lockMember(memberId);
        Optional<MemberSnapshot> found = memberQueryPort.findById(memberId);
        if (found.isEmpty()) {
            return;
        }
        MemberSnapshot member = found.get();
        Set<EvidenceKey> trueNow = new HashSet<>();
        SignalEvaluationContext profile = profileContext(member, now);
        for (SignalEvaluator evaluator : signalEvaluators) {
            evaluator
                    .evaluate(profile)
                    .ifPresent(f -> trueNow.add(new EvidenceKey(f.signalCode(), f.dedupKey())));
        }
        RiskEvaluationOutcome outcome =
                judge(memberId, member.telegramUserId(), relevantEvidence(memberId, trueNow, now));
        if (riskRepository.findCurrentLevel(memberId).orElse(null) != outcome.riskLevel()) {
            record(memberId, outcome, now);
        }
    }

    private SignalEvaluationContext profileContext(MemberSnapshot member, Instant now) {
        DetectionThresholds settings = settingsProvider.currentThresholds();
        return new SignalEvaluationContext(
                member.id(),
                member.telegramUserId(),
                member.currentUsername(),
                member.firstName(),
                member.lastName(),
                member.bio(),
                member.hasProfilePhoto(),
                member.joinedAt(),
                false,
                0L,
                settings.b1MinWaveSize(),
                settings.c2RecentJoinHours(),
                null,
                0L,
                now);
    }

    private void evaluateAndPersist(
            UUID memberId, long telegramUserId, SignalEvaluationContext ctx, Instant now) {
        riskRepository.lockMember(memberId);
        boolean anyNewEvidence = false;
        Set<EvidenceKey> trueNow = new HashSet<>();
        for (SignalEvaluator evaluator : signalEvaluators) {
            Optional<SignalFinding> findingOpt = evaluator.evaluate(ctx);
            if (findingOpt.isEmpty()) {
                continue;
            }
            SignalFinding finding = findingOpt.get();
            trueNow.add(new EvidenceKey(finding.signalCode(), finding.dedupKey()));
            boolean inserted =
                    evidenceRepository.insertIfAbsent(
                            new NewEvidence(
                                    UuidV7.generate(clock),
                                    memberId,
                                    finding.signalCode(),
                                    finding.occurredAt(),
                                    finding.externalLink(),
                                    finding.summary(),
                                    finding.details(),
                                    finding.dedupKey(),
                                    now));
            if (inserted) {
                anyNewEvidence = true;
            }
        }
        if (!anyNewEvidence) {
            return;
        }

        List<StoredEvidence> stored = relevantEvidence(memberId, trueNow, now);
        RiskEvaluationOutcome outcome = judge(memberId, telegramUserId, stored);
        record(memberId, outcome, now);

        if (outcome.riskLevel() == RiskLevel.LOW) {
            log.info("LOW risk recorded for memberId={} score={}", memberId, outcome.riskScore());
        }

        if (outcome.notifyImmediate() || outcome.includeInDigest()) {
            List<EvidenceLine> recentLines =
                    stored.stream()
                            .limit(5)
                            .map(
                                    e ->
                                            new EvidenceLine(
                                                    e.signalCode().name(),
                                                    e.occurredAt(),
                                                    e.summary(),
                                                    e.externalLink()))
                            .toList();
            eventPublisher.publishRiskEvaluated(
                    new RiskEvaluatedEvent(
                            memberId,
                            telegramUserId,
                            outcome.riskLevel().name(),
                            outcome.riskScore(),
                            outcome.explanation(),
                            outcome.notifyImmediate(),
                            outcome.includeInDigest(),
                            recentLines,
                            now));
        }
    }

    private List<StoredEvidence> relevantEvidence(
            UUID memberId, Set<EvidenceKey> trueNow, Instant now) {
        Instant clearedAt = clearedAt(memberId);
        Instant relevantSince = latest(clearedAt, relevantSince(now));
        return evidenceRepository.findByMemberId(memberId).stream()
                .filter(
                        e ->
                                e.createdAt()
                                        .isAfter(
                                                trueNow.contains(EvidenceKey.of(e))
                                                        ? clearedAt
                                                        : relevantSince))
                .toList();
    }

    private RiskEvaluationOutcome judge(
            UUID memberId, long telegramUserId, List<StoredEvidence> stored) {
        List<EvidenceItem> items =
                stored.stream()
                        .map(
                                e ->
                                        new EvidenceItem(
                                                e.signalCode(),
                                                e.dedupKey(),
                                                e.occurredAt(),
                                                e.externalLink(),
                                                e.summary()))
                        .toList();

        boolean whitelisted = whitelistLookup.isWhitelisted(memberId);
        boolean protectedAdmin =
                settingsProvider.configuredAdminTelegramIds().contains(telegramUserId)
                        || memberQueryPort
                                .findById(memberId)
                                .map(MemberSnapshot::groupAdmin)
                                .orElse(false);

        return RiskDecisionEngine.evaluate(items, whitelisted, protectedAdmin);
    }

    private void record(UUID memberId, RiskEvaluationOutcome outcome, Instant now) {
        riskRepository.recordCurrentAssessment(
                UuidV7.generate(clock),
                memberId,
                outcome.riskLevel(),
                outcome.riskScore(),
                outcome.explanation(),
                now);
    }

    /** Evidence up to the last FALSE_POSITIVE decision was judged and dismissed by an admin. */
    private Instant clearedAt(UUID memberId) {
        return whitelistLookup.findClearedAt(memberId).orElse(Instant.EPOCH);
    }

    private Instant relevantSince(Instant now) {
        return now.minus(Duration.ofDays(properties.detection().evidenceRelevanceDays()));
    }

    private static Instant latest(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    /**
     * Identifies a finding. Some (a link in the profile, a weak profile) are recorded only once per
     * member, so the old record speaks for a finding that is true again now.
     */
    private record EvidenceKey(SignalCode signalCode, String dedupKey) {
        static EvidenceKey of(StoredEvidence evidence) {
            return new EvidenceKey(evidence.signalCode(), evidence.dedupKey());
        }
    }
}
