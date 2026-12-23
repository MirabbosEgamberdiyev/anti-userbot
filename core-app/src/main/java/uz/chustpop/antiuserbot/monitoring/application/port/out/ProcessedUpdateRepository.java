package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;

public interface ProcessedUpdateRepository {

    boolean markIfNew(long updateId, String updateType, Instant receivedAt);
}
