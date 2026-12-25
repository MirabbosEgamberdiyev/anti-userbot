package uz.chustpop.antiuserbot.externalsource.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceEventPublisher;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceMetrics;
import uz.chustpop.antiuserbot.externalsource.application.port.out.WorkerHeartbeatRepository;
import uz.chustpop.antiuserbot.externalsource.application.port.out.WorkerHeartbeatRepository.HeartbeatTransition;
import uz.chustpop.antiuserbot.externalsource.domain.event.SourcesUnavailableEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.WorkerHealthChangedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

@Service
public class MonitorWorkerHeartbeatService implements MonitorWorkerHeartbeatUseCase {

    private final WorkerHeartbeatRepository repository;
    private final ExternalSourceEventPublisher eventPublisher;
    private final ExternalSourceMetrics metrics;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public MonitorWorkerHeartbeatService(
            WorkerHeartbeatRepository repository,
            ExternalSourceEventPublisher eventPublisher,
            ExternalSourceMetrics metrics,
            AntiUserbotProperties properties,
            Clock clock) {
        this.repository = repository;
        this.eventPublisher = eventPublisher;
        this.metrics = metrics;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void recordHeartbeat(String workerId, String status, int activeSourcesCount) {
        recordHeartbeat(workerId, status, activeSourcesCount, null, null);
    }

    @Override
    @Transactional
    public void recordHeartbeat(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail) {
        Instant now = clock.instant();
        HeartbeatTransition transition =
                repository.upsertHeartbeat(
                        workerId,
                        status,
                        activeSourcesCount,
                        authState,
                        detail,
                        staleThreshold(now),
                        now);
        boolean healthy = "UP".equalsIgnoreCase(status);
        metrics.setWorkerUp(healthy);
        if (transition.recoveredToUp()) {
            eventPublisher.publishWorkerHealthChanged(
                    new WorkerHealthChangedEvent(workerId, true, status, authState, detail, now));
        } else if (transition.newlyUnhealthyAlert()) {
            eventPublisher.publishWorkerHealthChanged(
                    new WorkerHealthChangedEvent(workerId, false, status, authState, detail, now));
        }
    }

    @Override
    @Transactional
    public void recordUnopenedSources(List<Long> chatIds) {
        List<String> newlyUnopened = repository.markUnopenedSources(chatIds, clock.instant());
        if (!newlyUnopened.isEmpty()) {
            eventPublisher.publishSourcesUnavailable(new SourcesUnavailableEvent(newlyUnopened));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkerStatusView> latestStatus() {
        return repository.findLatest();
    }

    @Override
    @Transactional
    public void checkStaleWorkers() {
        if (!repository.tryAcquireStaleCheckLock()) {
            return;
        }
        Instant now = clock.instant();
        List<String> newlyDownWorkers =
                repository.markStaleWorkersDownAndReturnNewlyDown(staleThreshold(now), now);
        if (!newlyDownWorkers.isEmpty()) {
            metrics.setWorkerUp(false);
            for (String workerId : newlyDownWorkers) {
                eventPublisher.publishWorkerHealthChanged(
                        new WorkerHealthChangedEvent(workerId, false, "DOWN", now));
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isWorkerHealthy() {
        return repository.hasHealthyWorkerSince(staleThreshold(clock.instant()));
    }

    private Instant staleThreshold(Instant now) {
        return now.minus(
                Duration.ofMinutes(properties.detection().workerHeartbeatTimeoutMinutes()));
    }
}
