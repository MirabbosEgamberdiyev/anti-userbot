package uz.chustpop.antiuserbot.monitoring.application.port.out;

import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;

public interface MonitoringEventPublisher {

    void publish(MemberActivityRecordedEvent event);
}
