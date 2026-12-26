package uz.chustpop.antiuserbot.monitoring.application.port.out;

import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.WatchedGroupChangedEvent;

public interface MonitoringEventPublisher {

    void publish(MemberActivityRecordedEvent event);

    void publish(WatchedGroupChangedEvent event);
}
