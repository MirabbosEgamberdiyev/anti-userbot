package uz.chustpop.antiuserbot.admin.application.usecase;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.AntiScraperRepository;
import uz.chustpop.antiuserbot.admin.domain.CanaryTrap;
import uz.chustpop.antiuserbot.admin.domain.LeakSuspectSummary;
import uz.chustpop.antiuserbot.admin.domain.ScraperWatchlistPattern;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyTextQueryPort;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyTextQueryPort.ParsedCardView;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyTextQueryPort.TextAnalysis;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort.CandidateGroupAdRow;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort.CrossGroupSilentMemberRow;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort.GroupMessageRef;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort.SilentJoinerRow;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupBotAddedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMessageWatchlistEvent;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.PiiRedactor;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

/**
 * Coordinates anti-scraper defenses against wrapped taxi order-relay bots ({@code @tezkor_taxibot},
 * {@code @GroupHelpTaxsiBot}, and similar VIP/relay bots):
 *
 * <ul>
 *   <li>Wrapped card inspection (backlink {@code msg_id}, canary code/phone, body SimHash)
 *   <li>Canary/honeypot trap lifecycle with AES-GCM encrypted optional phone numbers
 *   <li>Leak-window silent joiner correlation (honest statistical candidates, never auto-ban)
 *   <li>OWNER-only cross-group silent member intersection
 *   <li>Configurable competitor bot/VIP watchlist alerting on group messages &amp; added bots
 * </ul>
 */
@Service
public class AntiScraperService {

    private static final Logger log = LoggerFactory.getLogger(AntiScraperService.class);
    private static final int DEFAULT_CORRELATION_WINDOW_HOURS = 48;
    private static final int MAX_JOINERS_PER_LEAK = 25;
    private static final int MIN_CANDIDATE_LEAKS_HIGHLIGHT = 3;
    private static final Set<String> VALID_PATTERN_TYPES =
            Set.of("BOT_USERNAME", "ADMIN_USERNAME", "TEXT_PHRASE", "INVITE_LINK");
    private static final Set<String> VALID_SEVERITIES = Set.of("HIGH", "MEDIUM");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AntiScraperRepository repository;
    private final AntiScraperLookupPort lookupPort;
    private final ClassifyTextQueryPort classifyPort;
    private final MonitoredChatPort monitoredChatPort;
    private final AdminNotificationPort notificationPort;
    private final RecordAdminActionUseCase auditUseCase;
    private final DetectionSettingsProvider settingsProvider;
    private final Clock clock;

    public AntiScraperService(
            AntiScraperRepository repository,
            AntiScraperLookupPort lookupPort,
            ClassifyTextQueryPort classifyPort,
            MonitoredChatPort monitoredChatPort,
            AdminNotificationPort notificationPort,
            RecordAdminActionUseCase auditUseCase,
            DetectionSettingsProvider settingsProvider,
            Clock clock) {
        this.repository = repository;
        this.lookupPort = lookupPort;
        this.classifyPort = classifyPort;
        this.monitoredChatPort = monitoredChatPort;
        this.notificationPort = notificationPort;
        this.auditUseCase = auditUseCase;
        this.settingsProvider = settingsProvider;
        this.clock = clock;
    }

    @Transactional
    public CanaryTrap createCanaryTrap(
            UUID monitoredChatId,
            String customBody,
            String optionalRawPhone,
            String notes,
            long actorTelegramId,
            String actorRole) {
        Instant now = clock.instant();
        String code = "PB" + (10000 + RANDOM.nextInt(89999));
        String body =
                customBody != null && !customBody.isBlank()
                        ? customBody.trim()
                        : "Popdan Toshkentga bugun 2 ta odam bor, mashina kerak";
        String cleanPhone = null;
        byte[] encryptedPhone = null;
        byte[] phoneHmac = null;
        if (optionalRawPhone != null && !optionalRawPhone.isBlank()) {
            Optional<String> extracted = classifyPort.extractPhoneE164(optionalRawPhone);
            if (extracted.isEmpty()) {
                throw new IllegalArgumentException(
                        "Telefon raqami noto‘g‘ri formatda. Masalan: +998901234567");
            }
            cleanPhone = extracted.get();
            encryptedPhone = classifyPort.encryptPhone(cleanPhone);
            phoneHmac = classifyPort.hmacPhone(cleanPhone).orElse(null);
        }
        StringBuilder messageBuilder = new StringBuilder(body);
        if (cleanPhone != null) {
            messageBuilder.append("\nTel: ").append(cleanPhone);
        }
        messageBuilder.append("\n#").append(code);
        String finalText = messageBuilder.toString();

        UUID id = UuidV7.generate(clock);
        repository.insertCanaryTrap(
                id,
                monitoredChatId,
                code,
                PiiRedactor.maskPhones(finalText),
                encryptedPhone,
                phoneHmac,
                actorTelegramId,
                notes != null && !notes.isBlank() ? notes.trim() : null,
                now);
        // Never log raw phone or plaintext secret; audit only masked metadata.
        auditUseCase.record(
                new AdminAction(
                        actorTelegramId,
                        null,
                        actorRole,
                        "CANARY_TRAP_CREATED",
                        null,
                        Map.of(
                                "canaryId",
                                id.toString(),
                                "canaryCode",
                                code,
                                "monitoredChatId",
                                monitoredChatId.toString(),
                                "hasPhone",
                                phoneHmac != null)));
        return repository
                .findCanaryById(id)
                .map(
                        t ->
                                new CanaryTrap(
                                        t.id(),
                                        t.monitoredChatId(),
                                        t.canaryCode(),
                                        finalText,
                                        t.hasPhone(),
                                        t.postedTelegramMessageId(),
                                        t.postedAt(),
                                        t.createdByTelegramId(),
                                        t.status(),
                                        t.triggeredAt(),
                                        t.leakDelaySeconds(),
                                        t.reportedSourceLabel(),
                                        t.notes(),
                                        t.createdAt(),
                                        t.updatedAt(),
                                        t.version()))
                .orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<CanaryTrap> listCanaryTraps(UUID monitoredChatId, int limit) {
        return repository.findCanaryTraps(monitoredChatId, Math.max(1, Math.min(limit, 100)));
    }

    @Transactional
    public boolean expireCanaryTrap(
            UUID monitoredChatId, UUID canaryId, long actorTelegramId, String actorRole) {
        boolean updated = repository.expireCanary(monitoredChatId, canaryId, clock.instant());
        if (updated) {
            auditUseCase.record(
                    new AdminAction(
                            actorTelegramId,
                            null,
                            actorRole,
                            "CANARY_TRAP_EXPIRED",
                            null,
                            Map.of(
                                    "canaryId", canaryId.toString(),
                                    "monitoredChatId", monitoredChatId.toString())));
        }
        return updated;
    }

    /**
     * Inspects a suspected stolen card or plain text forwarded/pasted by an admin. Checks:
     *
     * <ol>
     *   <li>Canary traps (by unique code or encrypted phone HMAC)
     *   <li>Exact backlink {@code t.me/<chat>/<msg_id>} in {@code group_messages}
     *   <li>Recent group ads by phone HMAC or body SimHash similarity
     * </ol>
     */
    @Transactional
    public InspectAdResult inspectSuspectedAd(
            UUID monitoredChatId, String rawText, long actorTelegramId, String actorRole) {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("Tekshirish uchun xabar matnini yuboring.");
        }
        Instant now = clock.instant();
        ParsedCardView card = classifyPort.parseCard(rawText);
        String bodyForMatch =
                card.cardDetected() && !card.extractedBodyText().isBlank()
                        ? card.extractedBodyText()
                        : rawText.trim();
        Optional<byte[]> phoneHmac =
                card.extractedPhone() != null
                        ? classifyPort.hmacPhone(card.extractedPhone())
                        : classifyPort.hmacPhone(bodyForMatch);

        // 1) Canary trap match (code or phone HMAC)
        Optional<CanaryTrap> canaryOpt =
                card.extractedCanaryCode() != null
                        ? repository.findCanaryByCode(monitoredChatId, card.extractedCanaryCode())
                        : Optional.empty();
        if (canaryOpt.isEmpty() && phoneHmac.isPresent()) {
            canaryOpt = repository.findActiveCanaryByPhoneHmac(monitoredChatId, phoneHmac.get());
        }
        if (canaryOpt.isPresent()) {
            CanaryTrap trap = canaryOpt.get();
            Instant postedAt = trap.postedAt() != null ? trap.postedAt() : trap.createdAt();
            long delaySec = Math.max(0L, Duration.between(postedAt, now).getSeconds());
            String sourceLabel =
                    card.extractedSourceTitle() != null
                            ? card.extractedSourceTitle()
                            : "Admin tekshiruvi";
            boolean newlyTriggered =
                    repository.markCanaryTriggered(trap.id(), now, delaySec, sourceLabel);
            List<SilentJoinerRow> silentJoiners =
                    recordCorrelations(
                            monitoredChatId,
                            "canary:" + trap.id(),
                            postedAt,
                            "Tuzoq e’lon ("
                                    + trap.canaryCode()
                                    + ") sizgan paytda guruhda yangi edi");
            auditUseCase.record(
                    new AdminAction(
                            actorTelegramId,
                            null,
                            actorRole,
                            "CANARY_TRAP_TRIGGERED",
                            null,
                            Map.of(
                                    "canaryId",
                                    trap.id().toString(),
                                    "canaryCode",
                                    trap.canaryCode(),
                                    "delaySeconds",
                                    delaySec,
                                    "newlyTriggered",
                                    newlyTriggered)));
            return new InspectAdResult(
                    true,
                    "CANARY_TRAP",
                    100,
                    trap.canaryCode(),
                    null,
                    null,
                    null,
                    "Tuzoq e’lon",
                    postedAt,
                    delaySec,
                    card,
                    silentJoiners,
                    "Tuzoq e’lon ("
                            + trap.canaryCode()
                            + ") tasdiqlandi! "
                            + delaySec
                            + " soniya ichida sizgan.");
        }

        // 2) Exact backlink t.me/<group>/<msg_id> match
        if (card.sourceBacklinkMessageId() != null) {
            Optional<GroupMessageRef> refOpt =
                    lookupPort.findGroupMessageByTelegramMessageId(
                            monitoredChatId, card.sourceBacklinkMessageId());
            if (refOpt.isEmpty()
                    && card.sourceBacklinkChat() != null
                    && !card.sourceBacklinkChat().startsWith("c/")) {
                refOpt =
                        lookupPort
                                .findGroupMessageByChatUsernameAndMessageId(
                                        card.sourceBacklinkChat(), card.sourceBacklinkMessageId())
                                .filter(r -> monitoredChatId.equals(r.monitoredChatId()));
            }
            if (refOpt.isPresent()) {
                GroupMessageRef ref = refOpt.get();
                long delaySec =
                        ref.sentAt() != null
                                ? Math.max(0L, Duration.between(ref.sentAt(), now).getSeconds())
                                : 0L;
                List<SilentJoinerRow> silentJoiners =
                        recordCorrelations(
                                monitoredChatId,
                                "msg:" + ref.groupMessageId(),
                                ref.sentAt() != null ? ref.sentAt() : now,
                                "Asl xabar (#"
                                        + ref.telegramMessageId()
                                        + ") havola orqali o‘g‘irlangan paytda guruhda yangi edi");
                return new InspectAdResult(
                        true,
                        "BACKLINK_MSG_ID",
                        100,
                        null,
                        ref.telegramMessageId(),
                        ref.authorTelegramUserId(),
                        ref.authorUsername(),
                        ref.authorDisplayName(),
                        ref.sentAt(),
                        delaySec,
                        card,
                        silentJoiners,
                        "Asl xabar havola (ID #"
                                + ref.telegramMessageId()
                                + ") orqali 100% aniq topildi!");
            }
        }

        // 3) Similarity / phone HMAC fallback against recent group messages (last 72h)
        TextAnalysis analysis = classifyPort.analyzeWithoutPersisting(bodyForMatch);
        byte[] effectivePhoneHmac = phoneHmac.orElse(analysis.phoneHmac().orElse(null));
        double minSim = settingsProvider.currentThresholds().simhashMinSimilarity();
        List<CandidateGroupAdRow> candidates =
                lookupPort.findRecentGroupMessagesForMatch(
                        monitoredChatId, now.minus(Duration.ofHours(72)), now, 500);

        CandidateGroupAdRow best = null;
        int bestPct = 0;
        String bestReason = null;
        for (CandidateGroupAdRow cand : candidates) {
            boolean phoneMatch =
                    effectivePhoneHmac != null
                            && cand.phoneHmac() != null
                            && MessageDigest.isEqual(effectivePhoneHmac, cand.phoneHmac());
            double sim =
                    cand.simhash() != null
                            ? classifyPort.simhashSimilarity(analysis.simhash(), cand.simhash())
                            : 0.0;
            boolean exactHash =
                    analysis.normalizedTextHash() != null
                            && cand.normalizedTextHash() != null
                            && Arrays.equals(
                                    analysis.normalizedTextHash(), cand.normalizedTextHash());
            int pct = exactHash ? 100 : (int) Math.round(sim * 100);
            if (phoneMatch && pct < 90) {
                pct = 90;
            }
            if (exactHash || phoneMatch || sim >= minSim) {
                if (best == null || pct > bestPct) {
                    best = cand;
                    bestPct = pct;
                    bestReason =
                            exactHash
                                    ? "EXACT_BODY"
                                    : (phoneMatch ? "PHONE_MATCH" : "SIMILAR_BODY");
                }
            }
        }

        if (best != null) {
            long delaySec =
                    best.sentAt() != null
                            ? Math.max(0L, Duration.between(best.sentAt(), now).getSeconds())
                            : 0L;
            List<SilentJoinerRow> silentJoiners =
                    recordCorrelations(
                            monitoredChatId,
                            "msg:" + best.groupMessageId(),
                            best.sentAt() != null ? best.sentAt() : now,
                            "O‘xshash e’lon (#"
                                    + best.telegramMessageId()
                                    + ", "
                                    + bestPct
                                    + "%) sizgan paytda guruhda yangi edi");
            return new InspectAdResult(
                    true,
                    bestReason,
                    bestPct,
                    null,
                    best.telegramMessageId(),
                    best.authorTelegramUserId(),
                    best.authorUsername(),
                    best.authorDisplayName(),
                    best.sentAt(),
                    delaySec,
                    card,
                    silentJoiners,
                    "Asl e’lon " + bestPct + "% o‘xshashlik bilan topildi!");
        }

        return new InspectAdResult(
                false,
                "NO_MATCH",
                0,
                null,
                null,
                card.extractedSenderTelegramId(),
                card.extractedSenderUsername(),
                null,
                null,
                0L,
                card,
                List.of(),
                "Oxirgi 72 soat ichida bu guruhdan mos asl e’lon topilmadi.");
    }

    @Transactional
    public void correlateFromLeakEvent(LeakDetectedEvent event) {
        if (event == null || event.originalMemberId() == null) {
            return;
        }
        try {
            Optional<GroupMessageRef> refOpt =
                    event.externalMessageId() != null
                            ? lookupPort.findGroupMessageById(resolveGroupMessageIdFromLeak(event))
                            : Optional.empty();
            UUID monitoredChatId =
                    refOpt.map(GroupMessageRef::monitoredChatId)
                            .orElseGet(
                                    () ->
                                            monitoredChatPort.listAll().stream()
                                                    .filter(c -> c.status().name().equals("ACTIVE"))
                                                    .map(MonitoredChat::id)
                                                    .findFirst()
                                                    .orElse(null));
            if (monitoredChatId == null) {
                return;
            }
            Instant leakAt =
                    event.originalSentAt() != null ? event.originalSentAt() : clock.instant();
            String sourceLabel =
                    event.sourceUsername() != null && !event.sourceUsername().isBlank()
                            ? "@" + event.sourceUsername()
                            : event.sourceTitle();
            recordCorrelations(
                    monitoredChatId,
                    "leak:" + event.leakMatchId(),
                    leakAt,
                    "Tasdiqlangan e’lon sizishi ("
                            + (sourceLabel != null ? sourceLabel : "tashqi manba")
                            + ") paytida guruhda yangi edi");
        } catch (RuntimeException ex) {
            log.warn("Leak correlation skipped for leakMatchId={}", event.leakMatchId(), ex);
        }
    }

    private UUID resolveGroupMessageIdFromLeak(LeakDetectedEvent event) {
        return null;
    }

    private List<SilentJoinerRow> recordCorrelations(
            UUID monitoredChatId, String leakEventRef, Instant leakAt, String note) {
        List<SilentJoinerRow> joiners =
                lookupPort.findRecentSilentJoiners(
                        monitoredChatId,
                        leakAt,
                        DEFAULT_CORRELATION_WINDOW_HOURS,
                        MAX_JOINERS_PER_LEAK);
        Instant now = clock.instant();
        for (SilentJoinerRow j : joiners) {
            int score = j.messageCount() == 0 ? 15 : 5;
            if (Boolean.FALSE.equals(j.hasProfilePhoto())) {
                score += 10;
            }
            if (j.username() == null || j.username().isBlank()) {
                score += 5;
            }
            repository.insertLeakCorrelation(
                    UuidV7.generate(clock),
                    monitoredChatId,
                    leakEventRef,
                    j.memberId(),
                    j.telegramUserId(),
                    "JOINED_BEFORE_LEAK",
                    score,
                    leakAt,
                    note,
                    now);
        }
        return joiners;
    }

    @Transactional(readOnly = true)
    public List<LeakSuspectSummary> findSuspectCandidates(
            UUID monitoredChatId, int minHits, int limit) {
        int effectiveMin = Math.max(1, minHits);
        return repository.findLeakSuspectCandidates(
                monitoredChatId, effectiveMin, Math.max(1, Math.min(limit, 100)));
    }

    @Transactional(readOnly = true)
    public List<CrossGroupSilentMemberRow> findCrossGroupSuspects(List<UUID> chatIds, int limit) {
        if (chatIds == null || chatIds.size() < 2) {
            return List.of();
        }
        return lookupPort.findCrossGroupSilentMembers(chatIds, Math.max(1, Math.min(limit, 100)));
    }

    @Transactional(readOnly = true)
    public List<ScraperWatchlistPattern> listWatchlist(UUID monitoredChatId) {
        return repository.findWatchlistForChat(monitoredChatId);
    }

    @Transactional
    public ScraperWatchlistPattern addWatchlistPattern(
            UUID monitoredChatIdOrNull,
            String patternType,
            String rawValue,
            String label,
            String severity,
            long actorTelegramId,
            String actorRole) {
        String type =
                patternType != null ? patternType.trim().toUpperCase(Locale.ROOT) : "TEXT_PHRASE";
        if (!VALID_PATTERN_TYPES.contains(type)) {
            throw new IllegalArgumentException(
                    "Noto‘g‘ri qoida turi. Ruxsat etilganlar: BOT_USERNAME, ADMIN_USERNAME, TEXT_PHRASE, INVITE_LINK");
        }
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalArgumentException("Qiymat bo‘sh bo‘lmasligi kerak.");
        }
        String value = rawValue.trim().toLowerCase(Locale.ROOT);
        if (("BOT_USERNAME".equals(type) || "ADMIN_USERNAME".equals(type))
                && value.startsWith("@")) {
            value = value.substring(1);
        }
        if (value.length() < 3 || value.length() > 120) {
            throw new IllegalArgumentException(
                    "Qiymat uzunligi 3 dan 120 belgigacha bo‘lishi kerak.");
        }
        String sev = severity != null ? severity.trim().toUpperCase(Locale.ROOT) : "HIGH";
        if (!VALID_SEVERITIES.contains(sev)) {
            sev = "MEDIUM";
        }
        String cleanLabel =
                label != null && !label.isBlank() ? label.trim() : "Shubhali qoida: " + value;
        if (cleanLabel.length() > 120) {
            cleanLabel = cleanLabel.substring(0, 120);
        }
        UUID id = UuidV7.generate(clock);
        repository.insertWatchlistPattern(
                id,
                monitoredChatIdOrNull,
                type,
                value,
                cleanLabel,
                sev,
                actorTelegramId,
                clock.instant());
        auditUseCase.record(
                new AdminAction(
                        actorTelegramId,
                        null,
                        actorRole,
                        "WATCHLIST_PATTERN_ADDED",
                        null,
                        Map.of(
                                "patternId",
                                id.toString(),
                                "patternType",
                                type,
                                "patternValue",
                                value,
                                "scope",
                                monitoredChatIdOrNull == null
                                        ? "GLOBAL"
                                        : monitoredChatIdOrNull.toString())));
        return repository.findWatchlistById(id).orElseThrow();
    }

    @Transactional
    public boolean toggleWatchlistPattern(
            UUID patternId,
            UUID scopedChatIdOrNull,
            boolean active,
            long actorTelegramId,
            String actorRole) {
        Optional<ScraperWatchlistPattern> existingOpt = repository.findWatchlistById(patternId);
        if (existingOpt.isEmpty()) {
            return false;
        }
        ScraperWatchlistPattern existing = existingOpt.get();
        if (scopedChatIdOrNull != null && !scopedChatIdOrNull.equals(existing.monitoredChatId())) {
            throw new IllegalArgumentException(
                    "Umumiy platforma qoidasini faqat platforma egasi o‘zgartira oladi.");
        }
        boolean updated = repository.toggleWatchlistPattern(patternId, active, clock.instant());
        if (updated) {
            auditUseCase.record(
                    new AdminAction(
                            actorTelegramId,
                            null,
                            actorRole,
                            active ? "WATCHLIST_PATTERN_ENABLED" : "WATCHLIST_PATTERN_DISABLED",
                            null,
                            Map.of("patternId", patternId.toString())));
        }
        return updated;
    }

    @Transactional
    public boolean deleteWatchlistPattern(
            UUID patternId, UUID scopedChatIdOrNull, long actorTelegramId, String actorRole) {
        Optional<ScraperWatchlistPattern> existingOpt = repository.findWatchlistById(patternId);
        if (existingOpt.isEmpty()) {
            return false;
        }
        ScraperWatchlistPattern existing = existingOpt.get();
        if (scopedChatIdOrNull != null && !scopedChatIdOrNull.equals(existing.monitoredChatId())) {
            throw new IllegalArgumentException(
                    "Umumiy platforma qoidasini faqat platforma egasi o‘chira oladi.");
        }
        boolean deleted = repository.deleteWatchlistPattern(patternId);
        if (deleted) {
            auditUseCase.record(
                    new AdminAction(
                            actorTelegramId,
                            null,
                            actorRole,
                            "WATCHLIST_PATTERN_DELETED",
                            null,
                            Map.of("patternId", patternId.toString())));
        }
        return deleted;
    }

    @Transactional
    public void handleGroupBotAdded(GroupBotAddedEvent event) {
        Optional<MonitoredChat> chatOpt = monitoredChatPort.findByTelegramChatId(event.chatId());
        if (chatOpt.isEmpty()) {
            return;
        }
        MonitoredChat chat = chatOpt.get();
        List<ScraperWatchlistPattern> rules = repository.findActiveWatchlistForChat(chat.id());
        String botCandidate =
                (event.botUsername() != null ? "@" + event.botUsername() : "")
                        + " "
                        + (event.botFirstName() != null ? event.botFirstName() : "");
        ScraperWatchlistPattern matched =
                rules.stream()
                        .filter(
                                r ->
                                        classifyPort.matchesWatchlist(
                                                r.patternType(), r.patternValue(), botCandidate))
                        .findFirst()
                        .orElse(null);
        if (matched == null) {
            return;
        }
        String botLabel =
                event.botUsername() != null ? "@" + event.botUsername() : event.botFirstName();
        String adderLabel =
                event.addedByUsername() != null
                        ? "@" + event.addedByUsername()
                        : (event.addedByDisplayName() != null
                                ? event.addedByDisplayName()
                                : String.valueOf(event.addedByTelegramUserId()));
        String notice =
                "🚨 DIQQAT: Qora ro‘yxatdagi bot guruhga qo‘shildi!\n\n"
                        + "Guruh: "
                        + chat.title()
                        + "\n"
                        + "Bot: "
                        + botLabel
                        + " (ID: "
                        + event.botTelegramUserId()
                        + ")\n"
                        + "Qo‘shgan: "
                        + adderLabel
                        + " (ID: "
                        + event.addedByTelegramUserId()
                        + ")\n"
                        + "Qoida: "
                        + matched.label()
                        + "\n\n"
                        + "Avtomatik bloklash bajarilmadi — guruh sozlamalaridan tekshirib chora ko‘ring.";
        sendWatchlistNotice(chat, notice);
    }

    @Transactional
    public void handleGroupMessageWatchlist(GroupMessageWatchlistEvent event) {
        if (event.text() == null || event.text().isBlank()) {
            return;
        }
        Optional<MonitoredChat> chatOpt = monitoredChatPort.findByTelegramChatId(event.chatId());
        if (chatOpt.isEmpty()) {
            return;
        }
        MonitoredChat chat = chatOpt.get();
        List<ScraperWatchlistPattern> rules = repository.findActiveWatchlistForChat(chat.id());
        String haystack =
                event.text()
                        + " "
                        + (event.authorUsername() != null ? "@" + event.authorUsername() : "");
        ScraperWatchlistPattern matched =
                rules.stream()
                        .filter(
                                r ->
                                        classifyPort.matchesWatchlist(
                                                r.patternType(), r.patternValue(), haystack))
                        .findFirst()
                        .orElse(null);
        if (matched == null) {
            return;
        }
        String authorLabel =
                event.authorUsername() != null
                        ? "@" + event.authorUsername()
                        : (event.authorDisplayName() != null
                                ? event.authorDisplayName()
                                : (event.authorTelegramUserId() != null
                                        ? String.valueOf(event.authorTelegramUserId())
                                        : "Noma’lum"));
        String severityUz = "HIGH".equals(matched.severity()) ? "Yuqori xavf" : "O‘rtacha xavf";
        String snippet = PiiRedactor.maskPhones(event.text());
        if (snippet.length() > 240) {
            snippet = snippet.substring(0, 240) + "…";
        }
        String notice =
                "🚫 Shubhali bot/VIP reklama aniqlandi ("
                        + severityUz
                        + ")\n\n"
                        + "Guruh: "
                        + chat.title()
                        + "\n"
                        + "Muallif: "
                        + authorLabel
                        + (event.authorTelegramUserId() != null
                                ? " (ID: " + event.authorTelegramUserId() + ")"
                                : "")
                        + "\n"
                        + "Mos qoida: "
                        + matched.label()
                        + "\n"
                        + "Xabar parcha: "
                        + snippet
                        + "\n\n"
                        + "Avtomatik bloklash bajarilmadi — qarorni o‘zingiz qabul qiling.";
        sendWatchlistNotice(chat, notice);
    }

    private void sendWatchlistNotice(MonitoredChat chat, String notice) {
        if (chat.alertChatId() != null) {
            notificationPort.sendToChat(chat.alertChatId(), notice);
        } else {
            notificationPort.sendToAdminChat(notice);
        }
    }

    public static int defaultMinCandidateLeaks() {
        return MIN_CANDIDATE_LEAKS_HIGHLIGHT;
    }

    public Map<String, Object> inspectSummaryMap(InspectAdResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("matched", result.matched());
        map.put("matchReason", result.matchReason());
        map.put("similarityPercent", result.similarityPercent());
        map.put("delaySeconds", result.delaySeconds());
        map.put("summary", result.summaryUz());
        return map;
    }

    public record InspectAdResult(
            boolean matched,
            String matchReason,
            int similarityPercent,
            String canaryCode,
            Long originalTelegramMessageId,
            Long originalAuthorTelegramId,
            String originalAuthorUsername,
            String originalAuthorDisplayName,
            Instant originalSentAt,
            long delaySeconds,
            ParsedCardView parsedCard,
            List<SilentJoinerRow> silentJoinersAtLeak,
            String summaryUz) {}
}
