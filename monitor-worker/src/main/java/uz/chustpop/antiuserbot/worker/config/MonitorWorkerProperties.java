package uz.chustpop.antiuserbot.worker.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "monitor-worker")
public record MonitorWorkerProperties(
        @NotBlank String workerId,
        @NotBlank String coreAppBaseUrl,
        @NotBlank String internalApiSecret,
        @Valid @NotNull TdlibProperties tdlib) {

    public record TdlibProperties(
            boolean enabled,
            int apiId,
            String apiHash,
            String phoneNumber,
            @NotBlank String sessionDir,
            @Positive long sourceRefreshIntervalMs,
            @Positive long heartbeatIntervalMs) {}
}
