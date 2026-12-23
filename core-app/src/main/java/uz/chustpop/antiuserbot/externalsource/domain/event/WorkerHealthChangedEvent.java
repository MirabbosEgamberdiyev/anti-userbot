package uz.chustpop.antiuserbot.externalsource.domain.event;

import java.time.Instant;

public record WorkerHealthChangedEvent(
        String workerId,
        boolean healthy,
        String status,
        String authState,
        String detail,
        Instant occurredAt) {

    public WorkerHealthChangedEvent(
            String workerId, boolean healthy, String status, Instant occurredAt) {
        this(workerId, healthy, status, null, null, occurredAt);
    }
}
