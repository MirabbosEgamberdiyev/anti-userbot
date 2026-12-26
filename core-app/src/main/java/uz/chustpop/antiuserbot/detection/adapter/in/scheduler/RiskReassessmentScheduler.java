package uz.chustpop.antiuserbot.detection.adapter.in.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.detection.application.usecase.DetectionService;

@Component
public class RiskReassessmentScheduler {

    private final DetectionService detectionService;

    public RiskReassessmentScheduler(DetectionService detectionService) {
        this.detectionService = detectionService;
    }

    /** After the nightly retention job. */
    @Scheduled(cron = "${anti-userbot.detection.reassessment-cron:0 0 4 * * *}", zone = "UTC")
    public void reassess() {
        detectionService.findElevatedMembers().forEach(detectionService::reassess);
    }
}
