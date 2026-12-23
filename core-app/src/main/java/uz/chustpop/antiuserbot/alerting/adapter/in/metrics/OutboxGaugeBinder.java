package uz.chustpop.antiuserbot.alerting.adapter.in.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.ToDoubleFunction;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;

/**
 * Exposes the Telegram outbox backlog as gauges ({@code outbox_pending_tasks}, {@code
 * outbox_processing_tasks}, {@code outbox_failed_tasks_24h}, {@code outbox_oldest_pending_seconds})
 * so Prometheus can alert when alerts stop reaching admins. The snapshot is cached for a few
 * seconds so one scrape runs one query; a database error reports NaN instead of failing the scrape.
 */
@Component
public class OutboxGaugeBinder {

    private static final Duration CACHE_TTL = Duration.ofSeconds(5);

    private final AdminNotificationPort notificationPort;
    private final Clock clock;
    private OutboxSnapshot cached;
    private Instant cachedAt = Instant.EPOCH;

    public OutboxGaugeBinder(
            AdminNotificationPort notificationPort, MeterRegistry meterRegistry, Clock clock) {
        this.notificationPort = notificationPort;
        this.clock = clock;
        register(meterRegistry, "outbox_pending_tasks", s -> s.pending());
        register(meterRegistry, "outbox_processing_tasks", s -> s.processing());
        register(meterRegistry, "outbox_failed_tasks_24h", s -> s.failedLast24h());
        register(meterRegistry, "outbox_oldest_pending_seconds", s -> s.oldestPendingSeconds());
    }

    private void register(
            MeterRegistry registry, String name, ToDoubleFunction<OutboxSnapshot> extractor) {
        Gauge.builder(name, this, binder -> binder.read(extractor))
                .description("Telegram outbox backlog")
                .register(registry);
    }

    private synchronized double read(ToDoubleFunction<OutboxSnapshot> extractor) {
        Instant now = clock.instant();
        if (cached == null || now.isAfter(cachedAt.plus(CACHE_TTL))) {
            try {
                cached = notificationPort.outboxSnapshot();
                cachedAt = now;
            } catch (RuntimeException ex) {
                cached = null;
                return Double.NaN;
            }
        }
        return extractor.applyAsDouble(cached);
    }
}
