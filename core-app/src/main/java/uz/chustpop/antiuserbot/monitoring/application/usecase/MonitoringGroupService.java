package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

@Service
public class MonitoringGroupService implements MonitoredGroupProvider, LinkMonitoredGroupUseCase {

    private static final long UNCONFIGURED_PLACEHOLDER_ID = -1_000_000_000_000L;

    private final BotRuntimeStateRepository runtimeStateRepository;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public MonitoringGroupService(
            BotRuntimeStateRepository runtimeStateRepository,
            AntiUserbotProperties properties,
            Clock clock) {
        this.runtimeStateRepository = runtimeStateRepository;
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
    public Optional<LinkedGroup> linkedGroup() {
        Optional<BotRuntimeStateRepository.LinkedGroupState> runtime =
                runtimeStateRepository.findLinkedGroup();
        if (runtime.isPresent() && isValidGroupId(runtime.get().chatId())) {
            return Optional.of(
                    new LinkedGroup(runtime.get().chatId(), runtime.get().title(), "RUNTIME_LINK"));
        }
        Long configured = properties.telegram().monitoredGroupId();
        if (configured != null && isValidGroupId(configured)) {
            return Optional.of(new LinkedGroup(configured, null, "CONFIG"));
        }
        return Optional.empty();
    }

    @Override
    @Transactional
    public LinkedGroup linkGroup(long chatId, String title) {
        if (!isValidGroupId(chatId)) {
            throw new IllegalArgumentException("Invalid Telegram group chatId: " + chatId);
        }
        String normalizedTitle =
                (title == null || title.isBlank()) ? "Telegram Group" : title.trim();
        runtimeStateRepository.saveLinkedGroup(chatId, normalizedTitle, clock.instant());
        return new LinkedGroup(chatId, normalizedTitle, "RUNTIME_LINK");
    }

    @Override
    @Transactional
    public void unlinkGroup() {
        runtimeStateRepository.clearLinkedGroup();
    }

    private static boolean isValidGroupId(long chatId) {
        return chatId != 0L && chatId != UNCONFIGURED_PLACEHOLDER_ID;
    }
}
