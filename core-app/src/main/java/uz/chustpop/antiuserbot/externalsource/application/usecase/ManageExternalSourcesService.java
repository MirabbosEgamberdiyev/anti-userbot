package uz.chustpop.antiuserbot.externalsource.application.usecase;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceRepository;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSource;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceStatus;
import uz.chustpop.antiuserbot.externalsource.domain.ExternalSourceType;
import uz.chustpop.antiuserbot.externalsource.domain.WatchedGroupIsNotASourceException;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class ManageExternalSourcesService implements ManageExternalSourcesUseCase {

    private final ExternalSourceRepository repository;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final Clock clock;

    public ManageExternalSourcesService(
            ExternalSourceRepository repository,
            MonitoredGroupProvider monitoredGroupProvider,
            Clock clock) {
        this.repository = repository;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExternalSourceView> listAll() {
        return repository.findAll().stream()
                .filter(src -> src.status() != ExternalSourceStatus.REMOVED)
                .map(ManageExternalSourcesService::toView)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExternalSourceView> listForChat(UUID monitoredChatId) {
        if (monitoredChatId == null) {
            return listAll();
        }
        return repository.findForChat(monitoredChatId).stream()
                .filter(src -> src.status() != ExternalSourceStatus.REMOVED)
                .map(ManageExternalSourcesService::toView)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ExternalSourceView> findById(UUID id) {
        return repository.findById(id).map(ManageExternalSourcesService::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExternalSourceView> listActive() {
        return repository.findByStatus(ExternalSourceStatus.ACTIVE).stream()
                .map(ManageExternalSourcesService::toView)
                .toList();
    }

    @Override
    @Transactional
    public ExternalSourceView registerOrReactivate(RegisterExternalSourceCommand command) {
        refuseWatchedGroup(command.telegramChatId());
        ExternalSource saved =
                repository.upsertForChat(
                        UuidV7.generate(clock),
                        command.monitoredChatId(),
                        command.telegramChatId(),
                        command.username(),
                        command.title(),
                        ExternalSourceType.valueOf(command.sourceType().toUpperCase(Locale.ROOT)),
                        command.inviteLink(),
                        clock.instant());
        return toView(saved);
    }

    @Override
    @Transactional
    public ExternalSourceView updateStatus(
            UUID id, String newStatus, Optional<Long> expectedVersion) {
        ExternalSourceStatus targetStatus =
                ExternalSourceStatus.valueOf(newStatus.toUpperCase(Locale.ROOT));
        if (targetStatus == ExternalSourceStatus.ACTIVE) {
            repository
                    .findById(id)
                    .ifPresent(source -> refuseWatchedGroup(source.telegramChatId()));
        }
        ExternalSource updated =
                repository.updateStatus(id, targetStatus, expectedVersion, clock.instant());
        return toView(updated);
    }

    @Override
    @Transactional
    public void remove(UUID id, Optional<Long> expectedVersion) {
        repository.updateStatus(id, ExternalSourceStatus.REMOVED, expectedVersion, clock.instant());
    }

    /** Whoever repeats an ad inside the watched group would otherwise count as a copier. */
    private void refuseWatchedGroup(long chatId) {
        if (monitoredGroupProvider.isMonitored(chatId)) {
            throw new WatchedGroupIsNotASourceException();
        }
    }

    private static ExternalSourceView toView(ExternalSource source) {
        return new ExternalSourceView(
                source.id(),
                source.monitoredChatId(),
                source.telegramChatId(),
                source.username(),
                source.title(),
                source.sourceType().name(),
                source.status().name(),
                source.inviteLink(),
                source.createdAt(),
                source.updatedAt(),
                source.version());
    }
}
