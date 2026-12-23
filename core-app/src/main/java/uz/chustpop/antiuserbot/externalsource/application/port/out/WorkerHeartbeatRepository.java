package uz.chustpop.antiuserbot.externalsource.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase.WorkerStatusView;

public interface WorkerHeartbeatRepository {

    HeartbeatTransition upsertHeartbeat(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail,
            Instant now);

    Optional<WorkerStatusView> findLatest();

    boolean tryAcquireStaleCheckLock();

    List<String> markStaleWorkersDownAndReturnNewlyDown(Instant staleThreshold, Instant now);

    boolean hasHealthyWorkerSince(Instant staleThreshold);

    record HeartbeatTransition(boolean recoveredToUp, boolean newlyUnhealthyAlert) {}
}
