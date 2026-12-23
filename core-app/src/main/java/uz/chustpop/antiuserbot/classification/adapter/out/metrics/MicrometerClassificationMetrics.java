package uz.chustpop.antiuserbot.classification.adapter.out.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.classification.application.port.out.ClassificationMetrics;
import uz.chustpop.antiuserbot.classification.domain.MessageType;

@Component
public class MicrometerClassificationMetrics implements ClassificationMetrics {

    private final MeterRegistry meterRegistry;

    public MicrometerClassificationMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        for (MessageType type : MessageType.values()) {
            meterRegistry.counter("ads_classified_total", "type", type.name());
        }
    }

    @Override
    public void recordClassified(MessageType type) {
        meterRegistry.counter("ads_classified_total", "type", type.name()).increment();
    }
}
