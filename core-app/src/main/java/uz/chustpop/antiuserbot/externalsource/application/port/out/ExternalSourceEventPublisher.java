package uz.chustpop.antiuserbot.externalsource.application.port.out;

import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.SourcesUnavailableEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.WorkerHealthChangedEvent;

public interface ExternalSourceEventPublisher {

    void publishLeakDetected(LeakDetectedEvent event);

    void publishWorkerHealthChanged(WorkerHealthChangedEvent event);

    void publishSourcesUnavailable(SourcesUnavailableEvent event);
}
