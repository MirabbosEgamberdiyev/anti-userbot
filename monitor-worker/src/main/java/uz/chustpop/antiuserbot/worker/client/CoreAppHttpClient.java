package uz.chustpop.antiuserbot.worker.client;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;

@Component
public class CoreAppHttpClient {

    private static final String SECRET_HEADER = "X-Internal-Secret";

    private final RestClient restClient;
    private final String internalSecret;

    public CoreAppHttpClient(RestClient.Builder builder, MonitorWorkerProperties properties) {
        this.restClient = builder.baseUrl(properties.coreAppBaseUrl()).build();
        this.internalSecret = properties.internalApiSecret();
    }

    public List<ActiveSourceDto> fetchActiveSources() {
        ActiveSourceDto[] result =
                restClient
                        .get()
                        .uri("/internal/v1/external-sources/active")
                        .header(SECRET_HEADER, internalSecret)
                        .retrieve()
                        .body(ActiveSourceDto[].class);
        return result == null ? List.of() : Arrays.asList(result);
    }

    public IngestResponse forwardExternalMessage(ExternalMessagePayload payload) {
        return restClient
                .post()
                .uri("/internal/v1/external-messages")
                .header(SECRET_HEADER, internalSecret)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(IngestResponse.class);
    }

    public void sendHeartbeat(String workerId, String status, int activeSourcesCount) {
        sendHeartbeat(workerId, status, activeSourcesCount, null, null, null);
    }

    public void sendHeartbeat(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail,
            Collection<Long> unopenedSourceChatIds) {
        restClient
                .post()
                .uri("/internal/v1/monitor-worker/heartbeat")
                .header(SECRET_HEADER, internalSecret)
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                        new HeartbeatPayload(
                                workerId,
                                status,
                                activeSourcesCount,
                                authState,
                                detail,
                                unopenedSourceChatIds))
                .retrieve()
                .toBodilessEntity();
    }

    public record ActiveSourceDto(
            String id,
            long telegramChatId,
            String username,
            String title,
            String sourceType,
            String status) {}

    public record ExternalMessagePayload(
            long sourceChatId,
            long messageId,
            Long externalAuthorId,
            String externalAuthorUsername,
            String messageLink,
            String rawText,
            Instant publishedAt,
            Long forwardOriginUserId,
            Long forwardOriginChatId,
            boolean edited) {

        public ExternalMessagePayload(
                long sourceChatId,
                long messageId,
                Long externalAuthorId,
                String externalAuthorUsername,
                String messageLink,
                String rawText,
                Instant publishedAt) {
            this(
                    sourceChatId,
                    messageId,
                    externalAuthorId,
                    externalAuthorUsername,
                    messageLink,
                    rawText,
                    publishedAt,
                    null,
                    null,
                    false);
        }
    }

    public record IngestResponse(boolean accepted, boolean duplicate, int matchesFound) {}

    public record HeartbeatPayload(
            String workerId,
            String status,
            int activeSourcesCount,
            String authState,
            String detail,
            Collection<Long> unopenedSourceChatIds) {}
}
