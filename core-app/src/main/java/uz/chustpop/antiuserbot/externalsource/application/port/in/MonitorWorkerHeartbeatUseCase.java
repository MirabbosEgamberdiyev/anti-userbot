package uz.chustpop.antiuserbot.externalsource.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MonitorWorkerHeartbeatUseCase {

    void recordHeartbeat(String workerId, String status, int activeSourcesCount);

    /**
     * @param authState TDLib authorization state (e.g. WAIT_CODE), shown to admins
     * @param detail short sanitized reason (e.g. "FLOOD_WAIT 300s"), never secrets
     */
    void recordHeartbeat(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail);

    /** Reports sources that a connected worker cannot open; each failure is announced once. */
    void recordUnopenedSources(List<Long> chatIds);

    Optional<WorkerStatusView> latestStatus();

    record WorkerStatusView(
            String workerId,
            String status,
            String authState,
            String detail,
            Instant lastHeartbeatAt,
            int activeSourcesCount) {}

    void checkStaleWorkers();

    boolean isWorkerHealthy();
}
