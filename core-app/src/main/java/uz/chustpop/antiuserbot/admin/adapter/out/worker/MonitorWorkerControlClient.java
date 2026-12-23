package uz.chustpop.antiuserbot.admin.adapter.out.worker;

import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Internal HTTP client used by core-app admin bot commands to query TDLib worker status and relay
 * one-time OTP codes or 2FA passwords entered by an authorized Telegram admin.
 */
@Component
public class MonitorWorkerControlClient implements WorkerControlPort {

    private static final Logger log = LoggerFactory.getLogger(MonitorWorkerControlClient.class);
    private static final String SECRET_HEADER = "X-Internal-Secret";

    private final RestClient.Builder restClientBuilder;
    private final AntiUserbotProperties properties;

    public MonitorWorkerControlClient(
            RestClient.Builder restClientBuilder, AntiUserbotProperties properties) {
        this.restClientBuilder = restClientBuilder;
        this.properties = properties;
    }

    @Override
    public boolean isConfigured() {
        String baseUrl = properties.ops().monitorWorkerBaseUrl();
        return baseUrl != null && !baseUrl.isBlank();
    }

    @Override
    public Optional<WorkerControlStatus> fetchStatus() {
        if (!isConfigured()) {
            return Optional.empty();
        }
        try {
            WorkerControlStatus status =
                    client().get()
                            .uri("/internal/v1/tdlib/status")
                            .header(SECRET_HEADER, properties.security().internalApiSecret())
                            .retrieve()
                            .body(WorkerControlStatus.class);
            return Optional.ofNullable(status);
        } catch (Exception ex) {
            log.warn("Failed querying monitor-worker TDLib status: {}", LogSanitizer.describe(ex));
            return Optional.empty();
        }
    }

    @Override
    public AuthRelayResult submitCode(String code) {
        if (!isConfigured()) {
            return new AuthRelayResult(
                    false, "MONITOR_WORKER_BASE_URL sozlanmagan (core-app -> monitor-worker)");
        }
        try {
            AuthRelayResult res =
                    client().post()
                            .uri("/internal/v1/tdlib/auth/code")
                            .header(SECRET_HEADER, properties.security().internalApiSecret())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("code", code))
                            .retrieve()
                            .body(AuthRelayResult.class);
            return res != null ? res : new AuthRelayResult(false, "Bo'sh javob");
        } catch (Exception ex) {
            log.warn("Failed submitting TDLib OTP code: {}", LogSanitizer.describe(ex));
            return new AuthRelayResult(
                    false, "Worker bilan aloqa xatosi: " + LogSanitizer.describe(ex));
        }
    }

    @Override
    public AuthRelayResult submitPassword(String password) {
        if (!isConfigured()) {
            return new AuthRelayResult(
                    false, "MONITOR_WORKER_BASE_URL sozlanmagan (core-app -> monitor-worker)");
        }
        try {
            AuthRelayResult res =
                    client().post()
                            .uri("/internal/v1/tdlib/auth/password")
                            .header(SECRET_HEADER, properties.security().internalApiSecret())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("password", password))
                            .retrieve()
                            .body(AuthRelayResult.class);
            return res != null ? res : new AuthRelayResult(false, "Bo'sh javob");
        } catch (Exception ex) {
            log.warn("Failed submitting TDLib 2FA password: {}", LogSanitizer.describe(ex));
            return new AuthRelayResult(
                    false, "Worker bilan aloqa xatosi: " + LogSanitizer.describe(ex));
        }
    }

    private RestClient client() {
        return restClientBuilder.clone().baseUrl(properties.ops().monitorWorkerBaseUrl()).build();
    }
}
