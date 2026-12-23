package uz.chustpop.antiuserbot.detection.adapter.in.events;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.detection.application.usecase.DetectionService;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;

@Component
public class DetectionEventListener {

    private final DetectionService detectionService;

    public DetectionEventListener(DetectionService detectionService) {
        this.detectionService = detectionService;
    }

    @EventListener
    public void onMemberActivity(MemberActivityRecordedEvent event) {
        detectionService.handleMemberActivity(event);
    }

    @EventListener
    public void onLeakDetected(LeakDetectedEvent event) {
        detectionService.handleLeakDetected(event);
    }
}
