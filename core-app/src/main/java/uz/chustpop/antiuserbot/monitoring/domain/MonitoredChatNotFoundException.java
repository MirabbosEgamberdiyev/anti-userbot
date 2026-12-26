package uz.chustpop.antiuserbot.monitoring.domain;

import java.util.UUID;
import uz.chustpop.antiuserbot.shared.domain.DomainException;

public class MonitoredChatNotFoundException extends DomainException {

    public MonitoredChatNotFoundException(UUID id) {
        super("Monitored chat not found: " + id);
    }
}
