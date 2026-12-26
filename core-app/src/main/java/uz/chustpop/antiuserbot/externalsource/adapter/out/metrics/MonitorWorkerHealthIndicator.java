package uz.chustpop.antiuserbot.externalsource.adapter.out.metrics;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;

@Component("monitorWorker")
public class MonitorWorkerHealthIndicator implements HealthIndicator {

    private final MonitorWorkerHeartbeatUseCase heartbeatUseCase;

    public MonitorWorkerHealthIndicator(MonitorWorkerHeartbeatUseCase heartbeatUseCase) {
        this.heartbeatUseCase = heartbeatUseCase;
    }

    @Override
    public Health health() {
        boolean healthy = heartbeatUseCase.isWorkerHealthy();
        if (healthy) {
            return Health.up().withDetail("status", "UP").build();
        }
        return Health.unknown().withDetail("status", "NO_RECENT_HEARTBEAT").build();
    }
}
