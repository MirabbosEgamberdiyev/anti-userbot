package uz.chustpop.antiuserbot.externalsource.adapter.out.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.externalsource.application.port.out.ExternalSourceMetrics;

@Component
public class MicrometerExternalSourceMetrics implements ExternalSourceMetrics {

    private final MeterRegistry meterRegistry;
    private final AtomicInteger workerUpGauge = new AtomicInteger(0);

    public MicrometerExternalSourceMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        Gauge.builder("monitor_worker_up", workerUpGauge, AtomicInteger::get)
                .description("1 if monitor-worker heartbeat is healthy, 0 otherwise")
                .register(meterRegistry);
        meterRegistry.counter("leak_matches_total");
    }

    @Override
    public void recordLeakMatch() {
        meterRegistry.counter("leak_matches_total").increment();
    }

    @Override
    public void setWorkerUp(boolean up) {
        workerUpGauge.set(up ? 1 : 0);
    }
}
