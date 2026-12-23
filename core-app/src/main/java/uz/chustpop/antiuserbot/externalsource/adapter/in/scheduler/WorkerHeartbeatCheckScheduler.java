package uz.chustpop.antiuserbot.externalsource.adapter.in.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;

@Component
public class WorkerHeartbeatCheckScheduler {

    private final MonitorWorkerHeartbeatUseCase heartbeatUseCase;

    public WorkerHeartbeatCheckScheduler(MonitorWorkerHeartbeatUseCase heartbeatUseCase) {
        this.heartbeatUseCase = heartbeatUseCase;
    }

    @Scheduled(fixedDelayString = "${anti-userbot.detection.worker-check-interval-ms:60000}")
    public void checkStaleWorkers() {
        heartbeatUseCase.checkStaleWorkers();
    }
}
