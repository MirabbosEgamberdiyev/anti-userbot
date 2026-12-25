package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Counts consecutive processing failures per {@code update_id} so that both the webhook and the
 * poller retry a failed update a bounded number of times and then give up on it (poison update),
 * instead of losing it on the first transient failure or blocking forever.
 *
 * <p>Only failures caused by the update itself use up attempts. While the database is unreachable
 * every update fails, so those failures are retried for as long as the outage lasts.
 */
@Component
public class UpdateFailureTracker {

    static final int MAX_ATTEMPTS = 5;
    private static final int MAX_TRACKED = 1_000;
    private static final int MAX_CAUSE_DEPTH = 10;

    /** Connection lost, out of resources, server shutting down or restarting, system error. */
    private static final List<String> OUTAGE_SQL_STATE_CLASSES = List.of("08", "53", "57P", "58");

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
     *     {@link #MAX_ATTEMPTS} times for its own reasons and must be skipped
     */
    public boolean recordFailure(long updateId, String channel, Throwable cause) {
        if (isDatabaseOutage(cause)) {
            count(channel, "retry");
            return true;
        }
        if (failures.size() >= MAX_TRACKED) {
            failures.clear();
        }
        int attempts = failures.merge(updateId, 1, Integer::sum);
        boolean retry = attempts < MAX_ATTEMPTS;
        count(channel, retry ? "retry" : "dropped");
        if (!retry) {
            failures.remove(updateId);
        }
        return retry;
    }

    public void clear(long updateId) {
        failures.remove(updateId);
    }

    private void count(String channel, String outcome) {
        meterRegistry
                .counter("telegram_update_failures_total", "channel", channel, "outcome", outcome)
                .increment();
    }

    /**
     * The SQLSTATE decides when there is one: Spring also reports some errors caused by the data
     * (class 54, "program limit exceeded") as resource failures.
     */
    private static boolean isDatabaseOutage(Throwable cause) {
        boolean noConnection = false;
        int depth = 0;
        for (Throwable t = cause; t != null && depth < MAX_CAUSE_DEPTH; t = t.getCause(), depth++) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return OUTAGE_SQL_STATE_CLASSES.stream().anyMatch(sql.getSQLState()::startsWith);
            }
            noConnection |=
                    t instanceof CannotCreateTransactionException
                            || t instanceof CannotGetJdbcConnectionException
                            || t instanceof SQLTransientConnectionException;
        }
        return noConnection;
    }
}
