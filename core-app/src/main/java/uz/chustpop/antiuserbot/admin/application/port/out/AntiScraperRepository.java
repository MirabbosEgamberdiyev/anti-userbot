package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.admin.domain.CanaryTrap;
import uz.chustpop.antiuserbot.admin.domain.LeakSuspectSummary;
import uz.chustpop.antiuserbot.admin.domain.ScraperWatchlistPattern;

public interface AntiScraperRepository {

    void insertCanaryTrap(
            UUID id,
            UUID monitoredChatId,
            String canaryCode,
            String messageText,
            byte[] phoneEncrypted,
            byte[] phoneHmac,
            long createdByTelegramId,
            String notes,
            Instant now);

    List<CanaryTrap> findCanaryTraps(UUID monitoredChatId, int limit);

    Optional<CanaryTrap> findCanaryById(UUID canaryId);

    Optional<CanaryTrap> findCanaryByCode(UUID monitoredChatId, String canaryCode);

    Optional<CanaryTrap> findActiveCanaryByPhoneHmac(UUID monitoredChatId, byte[] phoneHmac);

    boolean markCanaryTriggered(
            UUID canaryId, Instant triggeredAt, long leakDelaySeconds, String sourceLabel);

    boolean expireCanary(UUID monitoredChatId, UUID canaryId, Instant now);

    boolean insertLeakCorrelation(
            UUID id,
            UUID monitoredChatId,
            String leakEventRef,
            UUID memberId,
            long telegramUserId,
            String correlationType,
            int scoreContribution,
            Instant observedAt,
            String evidenceNote,
            Instant now);

    List<LeakSuspectSummary> findLeakSuspectCandidates(
            UUID monitoredChatId, int minHits, int limit);

    List<ScraperWatchlistPattern> findWatchlistForChat(UUID monitoredChatId);

    List<ScraperWatchlistPattern> findActiveWatchlistForChat(UUID monitoredChatId);

    Optional<ScraperWatchlistPattern> findWatchlistById(UUID id);

    void insertWatchlistPattern(
            UUID id,
            UUID monitoredChatId,
            String patternType,
            String patternValue,
            String label,
            String severity,
            Long createdByTelegramId,
            Instant now);

    boolean toggleWatchlistPattern(UUID id, boolean active, Instant now);

    boolean deleteWatchlistPattern(UUID id);
}
