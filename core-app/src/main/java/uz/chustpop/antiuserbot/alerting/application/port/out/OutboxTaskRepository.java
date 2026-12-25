package uz.chustpop.antiuserbot.alerting.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface OutboxTaskRepository {

    void enqueue(
            UUID id,
            String taskType,
            UUID aggregateId,
            Map<String, Object> payload,
            Instant availableAt);

    /**
     * Claims due PENDING tasks plus PROCESSING tasks whose lease expired (the instance that claimed
     * them crashed before finishing) using {@code FOR UPDATE SKIP LOCKED}.
     */
    List<OutboxTask> claimPendingBatch(Instant now, Instant leaseExpiredBefore, int limit);

    OutboxStats stats(Instant now);

    record OutboxStats(long pending, long processing, long failed, long oldestPendingAgeSeconds) {}

    void markCompleted(UUID taskId, Instant now);

    void reschedule(UUID taskId, Instant nextAvailableAt, String lastError, Instant now);

    /**
     * Like {@link #reschedule} but the claim does not count as an attempt: Telegram answered 429, or
     * rejects the token or chat until an operator fixes it.
     */
    void deferWithoutAttempt(UUID taskId, Instant nextAvailableAt, String lastError, Instant now);

    /** Remembers how many parts of a multi-part notice were already delivered. */
    void recordSentParts(UUID taskId, int sentParts, Instant now);

    void markFailed(UUID taskId, String lastError, Instant now);

    record OutboxTask(
            UUID id,
            String taskType,
            UUID aggregateId,
            Map<String, Object> payload,
            int attempts) {}
}
