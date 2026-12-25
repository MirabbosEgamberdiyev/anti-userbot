package uz.chustpop.antiuserbot.externalsource.adapter.in.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.externalsource.application.usecase.LateGroupAdService;

@Component
public class LateGroupAdScheduler {

    private final LateGroupAdService lateGroupAdService;

    public LateGroupAdScheduler(LateGroupAdService lateGroupAdService) {
        this.lateGroupAdService = lateGroupAdService;
    }

    @Scheduled(fixedDelayString = "${anti-userbot.detection.late-ad-check-interval-ms:15000}")
    public void matchPendingAds() {
        lateGroupAdService.matchPendingAds();
    }
}
