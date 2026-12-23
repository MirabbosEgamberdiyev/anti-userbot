package uz.chustpop.antiuserbot.monitoring.adapter.out.events;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoringEventPublisher;
import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;

@Component
public class SpringMonitoringEventPublisher implements MonitoringEventPublisher {

    private final ApplicationEventPublisher delegate;

    public SpringMonitoringEventPublisher(ApplicationEventPublisher delegate) {
        this.delegate = delegate;
    }

    @Override
    public void publish(MemberActivityRecordedEvent event) {
        delegate.publishEvent(event);
    }
}
