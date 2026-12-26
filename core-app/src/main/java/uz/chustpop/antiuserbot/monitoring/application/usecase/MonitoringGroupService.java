package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository.LinkedGroupState;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoredChatRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoredChatRepository.UpsertMonitoredChatCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoringEventPublisher;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;
import uz.chustpop.antiuserbot.monitoring.domain.event.WatchedGroupChangedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class MonitoringGroupService
        implements MonitoredGroupProvider, LinkMonitoredGroupUseCase, MonitoredChatPort {

    private static final long UNCONFIGURED_PLACEHOLDER_ID = -1_000_000_000_000L;

    private final BotRuntimeStateRepository runtimeStateRepository;
    private final MonitoredChatRepository monitoredChatRepository;
    private final MemberRepository memberRepository;
    private final MonitoringEventPublisher eventPublisher;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public MonitoringGroupService(
            BotRuntimeStateRepository runtimeStateRepository,
            MonitoredChatRepository monitoredChatRepository,
            MemberRepository memberRepository,
            MonitoringEventPublisher eventPublisher,
            AntiUserbotProperties properties,
            Clock clock) {
        this.runtimeStateRepository = runtimeStateRepository;
        this.monitoredChatRepository = monitoredChatRepository;
        this.memberRepository = memberRepository;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public long monitoredGroupId() {
        return linkedGroup().map(LinkedGroup::chatId).orElse(0L);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isMonitored(long chatId) {
        if (!isValidGroupId(chatId)) {
            return false;
        }
        Optional<MonitoredChat> chatOpt = monitoredChatRepository.findByTelegramChatId(chatId);
        if (chatOpt.isPresent()) {
            return chatOpt.get().isActive();
        }
        long primary = monitoredGroupId();
        return primary != 0L && primary == chatId;
    }

    @Override
    @Transactional
    public Optional<UUID> resolveActiveChatId(long telegramChatId) {
        if (!isValidGroupId(telegramChatId)) {
            return Optional.empty();
        }
        Optional<MonitoredChat> chatOpt =
                monitoredChatRepository.findByTelegramChatId(telegramChatId);
        if (chatOpt.isPresent()) {
            return chatOpt.get().isActive() ? Optional.of(chatOpt.get().id()) : Optional.empty();
        }
        Optional<LinkedGroup> primary = linkedGroup();
        if (primary.isPresent() && primary.get().chatId() == telegramChatId) {
            MonitoredChat ensured =
                    ensureActiveChat(
                            telegramChatId,
                            inferChatType(telegramChatId),
                            primary.get().title() != null
                                    ? primary.get().title()
                                    : "Kuzatilayotgan guruh");
            return Optional.of(ensured.id());
        }
        return Optional.empty();
    }

    @Override
    @Transactional
    public Optional<UUID> primaryMonitoredChatId() {
        long primary = monitoredGroupId();
        if (primary != 0L) {
            Optional<UUID> resolved = resolveActiveChatId(primary);
            if (resolved.isPresent()) {
                return resolved;
            }
        }
        return monitoredChatRepository.findByStatus(MonitoredChatStatus.ACTIVE).stream()
                .findFirst()
                .map(MonitoredChat::id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findTelegramChatId(UUID monitoredChatId) {
        if (monitoredChatId == null) {
            return Optional.empty();
        }
        return monitoredChatRepository.findById(monitoredChatId).map(MonitoredChat::telegramChatId);
    }

    @Override
    @Transactional(readOnly = true)
    public long formerChatId() {
        return runtimeStateRepository
                .findLinkedGroup()
                .filter(LinkedGroupState::active)
                .map(LinkedGroupState::formerChatId)
                .orElse(0L);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LinkedGroup> linkedGroup() {
        Optional<LinkedGroupState> chosen = runtimeStateRepository.findLinkedGroup();
        if (chosen.isPresent()) {
            return chosen.filter(LinkedGroupState::active)
                    .map(g -> new LinkedGroup(g.chatId(), g.title(), "RUNTIME_LINK", g.since()));
        }
        Optional<Long> configured = configuredGroupId();
        if (configured.isPresent()) {
            return Optional.of(new LinkedGroup(configured.get(), null, "CONFIG"));
        }
        return monitoredChatRepository.findByStatus(MonitoredChatStatus.ACTIVE).stream()
                .findFirst()
                .map(
                        c ->
                                new LinkedGroup(
                                        c.telegramChatId(),
                                        c.title(),
                                        "MONITORED_CHAT",
                                        c.approvedAt()));
    }

    @Override
    @Transactional
    public LinkedGroup linkGroup(long chatId, String title) {
        if (!isValidGroupId(chatId)) {
            throw new IllegalArgumentException("Invalid Telegram group chatId: " + chatId);
        }
        Instant now = clock.instant();
        Optional<LinkedGroupState> last = lastGroup();
        boolean sameGroup = last.filter(g -> g.chatId() == chatId).isPresent();
        Instant since = null;
        long formerChatId = 0L;
        if (sameGroup) {
            since = last.get().since();
            formerChatId = last.get().formerChatId();
        } else if (last.isPresent()) {
            since = now;
            monitoredChatRepository
                    .findByTelegramChatId(last.get().chatId())
                    .filter(MonitoredChat::isActive)
                    .ifPresent(
                            prev ->
                                    monitoredChatRepository.updateStatus(
                                            prev.id(),
                                            MonitoredChatStatus.UNLINKED,
                                            null,
                                            null,
                                            null,
                                            null,
                                            Optional.empty(),
                                            now));
            memberRepository.forgetMemberships(now);
            eventPublisher.publish(new WatchedGroupChangedEvent(now));
        }
        String normalizedTitle =
                (title == null || title.isBlank()) ? "Telegram Group" : title.trim();
        runtimeStateRepository.saveLinkedGroup(
                new LinkedGroupState(chatId, normalizedTitle, since, true, formerChatId), now);
        ensureActiveChat(chatId, inferChatType(chatId), normalizedTitle);
        return new LinkedGroup(chatId, normalizedTitle, "RUNTIME_LINK", since);
    }

    @Override
    @Transactional
    public void unlinkGroup() {
        Instant now = clock.instant();
        lastGroup()
                .ifPresent(
                        g -> {
                            runtimeStateRepository.saveLinkedGroup(
                                    new LinkedGroupState(
                                            g.chatId(),
                                            g.title(),
                                            g.since(),
                                            false,
                                            g.formerChatId()),
                                    now);
                            monitoredChatRepository
                                    .findByTelegramChatId(g.chatId())
                                    .ifPresent(
                                            c ->
                                                    monitoredChatRepository.updateStatus(
                                                            c.id(),
                                                            MonitoredChatStatus.UNLINKED,
                                                            null,
                                                            null,
                                                            null,
                                                            null,
                                                            Optional.empty(),
                                                            now));
                        });
    }

    @Override
    @Transactional
    public void migrateGroup(long oldChatId, long newChatId, String title) {
        Instant now = clock.instant();
        lastGroup()
                .filter(g -> g.active() && g.chatId() == oldChatId && isValidGroupId(newChatId))
                .ifPresent(
                        g -> {
                            String nextTitle = title != null ? title : g.title();
                            runtimeStateRepository.saveLinkedGroup(
                                    new LinkedGroupState(
                                            newChatId, nextTitle, g.since(), true, oldChatId),
                                    now);
                            ensureActiveChat(newChatId, "SUPERGROUP", nextTitle);
                            monitoredChatRepository
                                    .findByTelegramChatId(oldChatId)
                                    .ifPresent(
                                            prev ->
                                                    monitoredChatRepository.updateStatus(
                                                            prev.id(),
                                                            MonitoredChatStatus.UNLINKED,
                                                            null,
                                                            null,
                                                            null,
                                                            null,
                                                            Optional.empty(),
                                                            now));
                        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MonitoredChat> findById(UUID id) {
        return monitoredChatRepository.findById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MonitoredChat> findByTelegramChatId(long telegramChatId) {
        return monitoredChatRepository.findByTelegramChatId(telegramChatId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MonitoredChat> listAll() {
        return monitoredChatRepository.findAll();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MonitoredChat> listByStatus(MonitoredChatStatus status) {
        return monitoredChatRepository.findByStatus(status);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MonitoredChat> listByIds(List<UUID> ids) {
        return monitoredChatRepository.findByIds(ids);
    }

    @Override
    @Transactional
    public MonitoredChat ensureActiveChat(long telegramChatId, String chatType, String title) {
        return ensureActiveChat(telegramChatId, chatType, title, null, null, true, true);
    }

    @Override
    @Transactional
    public MonitoredChat ensureActiveChat(
            long telegramChatId,
            String chatType,
            String title,
            String username,
            Long approvedByTelegramId,
            boolean botIsAdmin,
            boolean botCanBan) {
        if (telegramChatId >= 0) {
            throw new IllegalArgumentException(
                    "Telegram chatId must be negative: " + telegramChatId);
        }
        Instant now = clock.instant();
        String normalizedType = normalizeChatType(chatType, telegramChatId);
        String normalizedTitle =
                (title == null || title.isBlank())
                        ? "Telegram Chat " + telegramChatId
                        : title.trim();
        return monitoredChatRepository.upsert(
                new UpsertMonitoredChatCommand(
                        UuidV7.generate(clock),
                        telegramChatId,
                        normalizedType,
                        normalizedTitle,
                        username,
                        MonitoredChatStatus.ACTIVE,
                        null,
                        null,
                        null,
                        approvedByTelegramId,
                        now,
                        null,
                        properties.telegram().adminChatId(),
                        botIsAdmin,
                        botCanBan,
                        now));
    }

    @Override
    @Transactional
    public MonitoredChat registerWaitingAdmin(RegisterWaitingAdminCommand cmd) {
        if (cmd.telegramChatId() >= 0) {
            throw new IllegalArgumentException(
                    "Telegram chatId must be negative: " + cmd.telegramChatId());
        }
        Instant now = clock.instant();
        String normalizedType = normalizeChatType(cmd.chatType(), cmd.telegramChatId());
        String normalizedTitle =
                cmd.title() == null || cmd.title().isBlank()
                        ? "Chat " + cmd.telegramChatId()
                        : cmd.title().trim();
        return monitoredChatRepository.upsert(
                new UpsertMonitoredChatCommand(
                        UuidV7.generate(clock),
                        cmd.telegramChatId(),
                        normalizedType,
                        normalizedTitle,
                        cmd.username(),
                        MonitoredChatStatus.WAITING_ADMIN,
                        cmd.requestedByTelegramId(),
                        cmd.requestedByUsername(),
                        cmd.requestedByName(),
                        cmd.requestedByTelegramId(),
                        null,
                        null,
                        properties.telegram().adminChatId(),
                        cmd.botIsAdmin(),
                        cmd.botCanBan(),
                        now));
    }

    @Override
    @Transactional
    public MonitoredChat registerPendingApproval(RegisterPendingChatCommand cmd) {
        if (cmd.telegramChatId() >= 0) {
            throw new IllegalArgumentException(
                    "Telegram chatId must be negative: " + cmd.telegramChatId());
        }
        Instant now = clock.instant();
        String normalizedType = normalizeChatType(cmd.chatType(), cmd.telegramChatId());
        String normalizedTitle =
                cmd.title() == null || cmd.title().isBlank()
                        ? "Chat " + cmd.telegramChatId()
                        : cmd.title().trim();
        return monitoredChatRepository.upsert(
                new UpsertMonitoredChatCommand(
                        UuidV7.generate(clock),
                        cmd.telegramChatId(),
                        normalizedType,
                        normalizedTitle,
                        cmd.username(),
                        MonitoredChatStatus.PENDING_APPROVAL,
                        cmd.requestedByTelegramId(),
                        cmd.requestedByUsername(),
                        cmd.requestedByName(),
                        null,
                        null,
                        null,
                        null,
                        cmd.botIsAdmin(),
                        cmd.botCanBan(),
                        now));
    }

    @Override
    @Transactional
    public MonitoredChat approve(
            UUID chatId,
            long approvedByTelegramId,
            Long alertChatId,
            Optional<Long> expectedVersion) {
        Instant now = clock.instant();
        return monitoredChatRepository.updateStatus(
                chatId,
                MonitoredChatStatus.ACTIVE,
                approvedByTelegramId,
                now,
                null,
                alertChatId,
                expectedVersion,
                now);
    }

    @Override
    @Transactional
    public MonitoredChat reject(
            UUID chatId,
            long rejectedByTelegramId,
            Instant rejectedUntil,
            Optional<Long> expectedVersion) {
        Instant now = clock.instant();
        return monitoredChatRepository.updateStatus(
                chatId,
                MonitoredChatStatus.REJECTED,
                rejectedByTelegramId,
                null,
                rejectedUntil,
                null,
                expectedVersion,
                now);
    }

    @Override
    @Transactional
    public MonitoredChat changeStatus(
            UUID chatId, MonitoredChatStatus newStatus, Optional<Long> expectedVersion) {
        Instant now = clock.instant();
        return monitoredChatRepository.updateStatus(
                chatId, newStatus, null, null, null, null, expectedVersion, now);
    }

    @Override
    @Transactional
    public MonitoredChat updateSettings(
            UUID chatId,
            String title,
            Long alertChatId,
            Boolean botIsAdmin,
            Boolean botCanBan,
            Optional<Long> expectedVersion) {
        return updateMetadata(
                chatId, title, null, alertChatId, botIsAdmin, botCanBan, expectedVersion);
    }

    @Override
    @Transactional
    public MonitoredChat updateMetadata(
            UUID chatId,
            String title,
            String username,
            Long alertChatId,
            Boolean botIsAdmin,
            Boolean botCanBan,
            Optional<Long> expectedVersion) {
        return monitoredChatRepository.updateMetadata(
                chatId,
                title,
                username,
                alertChatId,
                botIsAdmin,
                botCanBan,
                expectedVersion,
                clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public List<MonitoredChat> findStalePendingBefore(Instant cutoff) {
        return monitoredChatRepository.findStalePendingBefore(cutoff);
    }

    private Optional<LinkedGroupState> lastGroup() {
        return runtimeStateRepository
                .findLinkedGroup()
                .or(
                        () ->
                                configuredGroupId()
                                        .map(id -> new LinkedGroupState(id, null, null, true, 0L)));
    }

    private Optional<Long> configuredGroupId() {
        return Optional.ofNullable(properties.telegram().monitoredGroupId())
                .filter(MonitoringGroupService::isValidGroupId);
    }

    private static boolean isValidGroupId(long chatId) {
        return chatId != 0L && chatId != UNCONFIGURED_PLACEHOLDER_ID;
    }

    private static String inferChatType(long chatId) {
        return chatId <= -1_000_000_000_000L ? "SUPERGROUP" : "GROUP";
    }

    private static String normalizeChatType(String raw, long chatId) {
        if (raw == null || raw.isBlank()) {
            return inferChatType(chatId);
        }
        String up = raw.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (up) {
            case "CHANNEL", "SUPERGROUP", "GROUP" -> up;
            default -> inferChatType(chatId);
        };
    }
}
