package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Counts consecutive processing failures per {@code update_id} so that both the webhook and the
 * poller retry a failed update a bounded number of times and then give up on it (poison update),
 * instead of losing it on the first transient failure or blocking forever.
 */
@Component
public class UpdateFailureTracker {

    static final int MAX_ATTEMPTS = 5;
    private static final int MAX_TRACKED = 1_000;

    private final Map<Long, Integer> failures = new ConcurrentHashMap<>();
    private final MeterRegistry meterRegistry;

    public UpdateFailureTracker(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        // Registered at 0 so dashboards and alerts see the series before the first failure.
        for (String channel : new String[] {"polling", "webhook"}) {
            for (String outcome : new String[] {"retry", "dropped"}) {
                meterRegistry.counter(
                        "telegram_update_failures_total", "channel", channel, "outcome", outcome);
            }
        }
    }

    /**
     * @return {@code true} when the update should be redelivered, {@code false} when it has failed
     *     {@link #MAX_ATTEMPTS} times and must be skipped
     */
    public boolean recordFailure(long updateId, String channel) {
        if (failures.size() >= MAX_TRACKED) {
            failures.clear();
        }
        int attempts = failures.merge(updateId, 1, Integer::sum);
        boolean retry = attempts < MAX_ATTEMPTS;
        meterRegistry
                .counter(
                        "telegram_update_failures_total",
                        "channel",
                        channel,
                        "outcome",
                        retry ? "retry" : "dropped")
                .increment();
        if (!retry) {
            failures.remove(updateId);
        }
        return retry;
    }

    public void clear(long updateId) {
        failures.remove(updateId);
    }
}
