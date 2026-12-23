package uz.chustpop.antiuserbot.detection.adapter.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uz.chustpop.antiuserbot.detection.domain.A1LeakSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.A2SourceFastCopySignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.A3AutomatedCopySignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.B1JoinWaveSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.B2MultiSourceLeakEvaluator;
import uz.chustpop.antiuserbot.detection.domain.C1ProfileLinkSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.C2WeakProfileSignalEvaluator;
import uz.chustpop.antiuserbot.detection.domain.SignalEvaluator;

@Configuration
public class SignalEvaluatorConfig {

    @Bean
    SignalEvaluator a1LeakSignalEvaluator() {
        return new A1LeakSignalEvaluator();
    }

    @Bean
    SignalEvaluator a2SourceFastCopySignalEvaluator() {
        return new A2SourceFastCopySignalEvaluator();
    }

    @Bean
    SignalEvaluator a3AutomatedCopySignalEvaluator() {
        return new A3AutomatedCopySignalEvaluator();
    }

    @Bean
    SignalEvaluator b1JoinWaveSignalEvaluator() {
        return new B1JoinWaveSignalEvaluator();
    }

    @Bean
    SignalEvaluator b2MultiSourceLeakEvaluator() {
        return new B2MultiSourceLeakEvaluator();
    }

    @Bean
    SignalEvaluator c1ProfileLinkSignalEvaluator() {
        return new C1ProfileLinkSignalEvaluator();
    }

    @Bean
    SignalEvaluator c2WeakProfileSignalEvaluator() {
        return new C2WeakProfileSignalEvaluator();
    }
}
