package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository.LinkedGroupState;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoringEventPublisher;
import uz.chustpop.antiuserbot.monitoring.domain.event.WatchedGroupChangedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

@Service
public class MonitoringGroupService implements MonitoredGroupProvider, LinkMonitoredGroupUseCase {

    private static final long UNCONFIGURED_PLACEHOLDER_ID = -1_000_000_000_000L;

    private final BotRuntimeStateRepository runtimeStateRepository;
    private final MemberRepository memberRepository;
    private final MonitoringEventPublisher eventPublisher;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public MonitoringGroupService(
            BotRuntimeStateRepository runtimeStateRepository,
            MemberRepository memberRepository,
            MonitoringEventPublisher eventPublisher,
            AntiUserbotProperties properties,
            Clock clock) {
        this.runtimeStateRepository = runtimeStateRepository;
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
        // What an admin decided in the bot wins over the configuration, also "watch nothing".
        Optional<LinkedGroupState> chosen = runtimeStateRepository.findLinkedGroup();
        if (chosen.isPresent()) {
            return chosen.filter(LinkedGroupState::active)
                    .map(g -> new LinkedGroup(g.chatId(), g.title(), "RUNTIME_LINK", g.since()));
        }
        return configuredGroupId().map(id -> new LinkedGroup(id, null, "CONFIG"));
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
            memberRepository.forgetMemberships(now);
            eventPublisher.publish(new WatchedGroupChangedEvent(now));
        }
        String normalizedTitle =
                (title == null || title.isBlank()) ? "Telegram Group" : title.trim();
        runtimeStateRepository.saveLinkedGroup(
                new LinkedGroupState(chatId, normalizedTitle, since, true, formerChatId), now);
        return new LinkedGroup(chatId, normalizedTitle, "RUNTIME_LINK", since);
    }

    @Override
    @Transactional
    public void unlinkGroup() {
        lastGroup()
                .ifPresent(
                        g ->
                                runtimeStateRepository.saveLinkedGroup(
                                        new LinkedGroupState(
                                                g.chatId(),
                                                g.title(),
                                                g.since(),
                                                false,
                                                g.formerChatId()),
                                        clock.instant()));
    }

    @Override
    @Transactional
    public void migrateGroup(long oldChatId, long newChatId, String title) {
        lastGroup()
                .filter(g -> g.active() && g.chatId() == oldChatId && isValidGroupId(newChatId))
                .ifPresent(
                        g ->
                                runtimeStateRepository.saveLinkedGroup(
                                        new LinkedGroupState(
                                                newChatId,
                                                title != null ? title : g.title(),
                                                g.since(),
                                                true,
                                                oldChatId),
                                        clock.instant()));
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
}
