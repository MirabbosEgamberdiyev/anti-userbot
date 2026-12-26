package uz.chustpop.antiuserbot.moderation.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.alerting.application.port.in.AlertUpdatePort;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository;
import uz.chustpop.antiuserbot.moderation.application.port.out.AdminAuditLogRepository.NewAuditLog;
import uz.chustpop.antiuserbot.moderation.application.port.out.WhitelistRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;
import uz.chustpop.antiuserbot.shared.domain.WhitelistLookup;

/** Manages whitelisted members and clears their open alerts when marked safe. */
@Service
public class WhitelistManagementService implements ManageWhitelistUseCase, WhitelistLookup {

    private final MemberQueryPort memberQueryPort;
    private final WhitelistRepository whitelistRepository;
    private final AlertUpdatePort alertUpdatePort;
    private final AdminAuditLogRepository auditLogRepository;
    private final Clock clock;

    public WhitelistManagementService(
            MemberQueryPort memberQueryPort,
            WhitelistRepository whitelistRepository,
            AlertUpdatePort alertUpdatePort,
            AdminAuditLogRepository auditLogRepository,
            Clock clock) {
        this.memberQueryPort = memberQueryPort;
        this.whitelistRepository = whitelistRepository;
        this.alertUpdatePort = alertUpdatePort;
        this.auditLogRepository = auditLogRepository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public boolean addToWhitelist(
            long telegramUserId, long actorTelegramId, String actorDisplayName, String reason) {
        return addToWhitelistInternal(
                memberQueryPort.findByTelegramUserId(telegramUserId),
                telegramUserId,
                actorTelegramId,
                actorDisplayName,
                reason);
    }

    @Override
    @Transactional
    public boolean addToWhitelistForChat(
            UUID monitoredChatId,
            long telegramUserId,
            Long actorTelegramId,
            String actorDisplayName,
            String reason) {
        return addToWhitelistInternal(
                memberQueryPort.findByChatAndTelegramUserId(monitoredChatId, telegramUserId),
                telegramUserId,
                actorTelegramId,
                actorDisplayName,
                reason);
    }

    private boolean addToWhitelistInternal(
            Optional<MemberSnapshot> memberOpt,
            long telegramUserId,
            Long actorTelegramId,
            String actorDisplayName,
            String reason) {
        if (memberOpt.isEmpty()) {
            return false;
        }
        MemberSnapshot member = memberOpt.get();
        Instant now = clock.instant();
        whitelistRepository.upsertWhitelist(
                UuidV7.generate(clock),
                member.id(),
                actorDisplayName,
                reason != null && !reason.isBlank() ? reason : "Admin Telegram whitelist command",
                now);
        clearAlertsOf(member.id(), actorDisplayName);
        auditLogRepository.append(
                new NewAuditLog(
                        UuidV7.generate(clock),
                        actorTelegramId,
                        actorDisplayName,
                        "ADMIN",
                        "WHITELIST_ADD",
                        member.id(),
                        telegramUserId,
                        Map.of("reason", reason != null ? reason : ""),
                        MDC.get("traceId"),
                        now));
        return true;
    }

    @Override
    @Transactional
    public boolean removeFromWhitelist(
            long telegramUserId, long actorTelegramId, String actorDisplayName) {
        return removeFromWhitelistInternal(
                memberQueryPort.findByTelegramUserId(telegramUserId),
                telegramUserId,
                actorTelegramId,
                actorDisplayName);
    }

    @Override
    @Transactional
    public boolean removeFromWhitelistForChat(
            UUID monitoredChatId,
            long telegramUserId,
            Long actorTelegramId,
            String actorDisplayName) {
        return removeFromWhitelistInternal(
                memberQueryPort.findByChatAndTelegramUserId(monitoredChatId, telegramUserId),
                telegramUserId,
                actorTelegramId,
                actorDisplayName);
    }

    private boolean removeFromWhitelistInternal(
            Optional<MemberSnapshot> memberOpt,
            long telegramUserId,
            Long actorTelegramId,
            String actorDisplayName) {
        if (memberOpt.isEmpty()) {
            return false;
        }
        MemberSnapshot member = memberOpt.get();
        Instant now = clock.instant();
        boolean removed = whitelistRepository.deactivateWhitelist(member.id(), now);
        if (removed) {
            auditLogRepository.append(
                    new NewAuditLog(
                            UuidV7.generate(clock),
                            actorTelegramId,
                            actorDisplayName,
                            "ADMIN",
                            "WHITELIST_REMOVE",
                            member.id(),
                            telegramUserId,
                            Map.of(),
                            MDC.get("traceId"),
                            now));
        }
        return removed;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isWhitelisted(UUID memberId) {
        return whitelistRepository.isWhitelisted(memberId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> findClearedAt(UUID memberId) {
        return whitelistRepository.findClearedAt(memberId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countWhitelisted() {
        return whitelistRepository.countActive();
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<WhitelistEntryView> listWhitelisted(int limit, int offset) {
        return whitelistRepository.findActiveEntries(limit, offset).stream()
                .map(
                        e ->
                                new WhitelistEntryView(
                                        e.telegramUserId(),
                                        e.username(),
                                        e.displayName(),
                                        e.reason(),
                                        e.updatedAt()))
                .toList();
    }

    /** The decision is about the member: nothing older may silence the member's next leak. */
    void clearAlertsOf(UUID memberId, String actorDisplayName) {
        alertUpdatePort
                .findOpenAlertIdForMember(memberId)
                .ifPresent(alertId -> closeAsFalsePositive(alertId, actorDisplayName));
        alertUpdatePort.endWatches(memberId);
    }

    void closeAsFalsePositive(UUID alertId, String actorDisplayName) {
        alertUpdatePort.markResolutionAndEditMessage(
                alertId,
                "FALSE_POSITIVE",
                null,
                "Xato deb belgilandi (oq ro'yxatda) — " + actorDisplayName);
    }
}
