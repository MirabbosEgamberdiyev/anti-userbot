package uz.chustpop.antiuserbot.externalsource.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;

public interface WorkerHeartbeatRepository {

    /**
     * @param stuckSince a worker that keeps reporting DOWN or STARTING since before this moment is
     *     no longer just reconnecting and is reported to the admins
     */
    HeartbeatTransition upsertHeartbeat(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail,
            Instant stuckSince,
            Instant now);

    /**
     * Remembers which active sources the worker cannot open.
     *
     * @return labels of those that admins were not told about yet
     */
    List<String> markUnopenedSources(List<Long> chatIds, Instant now);

    Optional<WorkerStatusView> findLatest();

    boolean tryAcquireStaleCheckLock();

    List<String> markStaleWorkersDownAndReturnNewlyDown(Instant staleThreshold, Instant now);

    boolean hasHealthyWorkerSince(Instant staleThreshold);

    record HeartbeatTransition(boolean recoveredToUp, boolean newlyUnhealthyAlert) {}
}
