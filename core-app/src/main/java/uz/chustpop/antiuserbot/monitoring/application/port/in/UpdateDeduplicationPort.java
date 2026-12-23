package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;

public interface UpdateDeduplicationPort {

    boolean markUpdateIfNew(long updateId, String updateType, Instant receivedAt);
}
