package uz.chustpop.antiuserbot.externalsource.adapter.in.scheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;

/**
 * Heartbeats are recorded by core-app itself, so after its own start or a database outage the last
 * one is old even when the worker is fine. The worker first gets time to report again.
 */
@Component
public class WorkerHeartbeatCheckScheduler {

    /** Several heartbeat intervals of the worker (30 s each). */
    private static final Duration GRACE = Duration.ofMinutes(2);

    private final MonitorWorkerHeartbeatUseCase heartbeatUseCase;
    private final Clock clock;
    private volatile Instant heartbeatsMissedUntil;

    public WorkerHeartbeatCheckScheduler(
            MonitorWorkerHeartbeatUseCase heartbeatUseCase, Clock clock) {
        this.heartbeatUseCase = heartbeatUseCase;
        this.clock = clock;
        this.heartbeatsMissedUntil = clock.instant();
    }

    @Scheduled(fixedDelayString = "${anti-userbot.detection.worker-check-interval-ms:60000}")
    public void checkStaleWorkers() {
        Instant now = clock.instant();
        if (now.isBefore(heartbeatsMissedUntil.plus(GRACE))) {
            return;
        }
        try {
            heartbeatUseCase.checkStaleWorkers();
        } catch (RuntimeException ex) {
            heartbeatsMissedUntil = clock.instant();
            throw ex;
        }
    }
}
