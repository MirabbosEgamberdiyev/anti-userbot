package uz.chustpop.antiuserbot.monitoring.adapter.out.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.UpdateKind;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoringMetrics;

@Component
public class MicrometerMonitoringMetrics implements MonitoringMetrics {

    private final MeterRegistry meterRegistry;

    /** Telegram error codes the alert rules and the dashboard look at. */
    private static final String[] TELEGRAM_ERROR_CODES = {
        "polling", "network", "400", "401", "403", "404", "409", "429"
    };

    public MicrometerMonitoringMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        // Registered at 0 so dashboards and alerts see the series before the first event.
        for (UpdateKind kind : UpdateKind.values()) {
            meterRegistry.counter("updates_received_total", "type", kind.name());
        }
        meterRegistry.counter("updates_received_total", "type", "DUPLICATE");
        for (String code : TELEGRAM_ERROR_CODES) {
            meterRegistry.counter("telegram_api_errors_total", "code", code);
        }
    }

    @Override
    public void recordUpdateReceived(String updateType) {
        meterRegistry.counter("updates_received_total", "type", updateType).increment();
    }
}
