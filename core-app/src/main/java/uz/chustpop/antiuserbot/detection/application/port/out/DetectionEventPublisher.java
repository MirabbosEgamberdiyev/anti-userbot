package uz.chustpop.antiuserbot.detection.application.port.out;

import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent;

public interface DetectionEventPublisher {

    void publishRiskEvaluated(RiskEvaluatedEvent event);
}
