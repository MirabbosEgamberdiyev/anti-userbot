package uz.chustpop.antiuserbot.externalsource.adapter.out.events;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceEventPublisher;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.SourcesUnavailableEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.WorkerHealthChangedEvent;

@Component
public class SpringExternalSourceEventPublisher implements ExternalSourceEventPublisher {

    private final ApplicationEventPublisher delegate;

    public SpringExternalSourceEventPublisher(ApplicationEventPublisher delegate) {
        this.delegate = delegate;
    }

    @Override
    public void publishLeakDetected(LeakDetectedEvent event) {
        delegate.publishEvent(event);
    }

    @Override
    public void publishSourcesUnavailable(SourcesUnavailableEvent event) {
        delegate.publishEvent(event);
    }

    @Override
    public void publishWorkerHealthChanged(WorkerHealthChangedEvent event) {
        delegate.publishEvent(event);
    }
}
