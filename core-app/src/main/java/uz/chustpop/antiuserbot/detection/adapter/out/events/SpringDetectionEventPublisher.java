package uz.chustpop.antiuserbot.detection.adapter.out.events;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.detection.application.port.out.DetectionEventPublisher;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent;

@Component
public class SpringDetectionEventPublisher implements DetectionEventPublisher {

    private final ApplicationEventPublisher delegate;

    public SpringDetectionEventPublisher(ApplicationEventPublisher delegate) {
        this.delegate = delegate;
    }

    @Override
    public void publishRiskEvaluated(RiskEvaluatedEvent event) {
        delegate.publishEvent(event);
    }
}
