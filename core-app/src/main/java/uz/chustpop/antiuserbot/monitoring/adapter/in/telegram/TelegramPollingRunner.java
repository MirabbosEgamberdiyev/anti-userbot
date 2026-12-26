package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Optional Bot API getUpdates long-polling adapter for environments without a public HTTPS webhook
 * URL (disabled by default; enable via {@code anti-userbot.telegram.polling-enabled=true}).
 * Persists {@code nextOffset} in PostgreSQL {@code bot_runtime_state} so restarts resume without
 * re-fetching old updates.
 */
@Component
@ConditionalOnProperty(name = "anti-userbot.telegram.polling-enabled", havingValue = "true")
public class TelegramPollingRunner implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TelegramPollingRunner.class);
    private static final String ALLOWED_UPDATES_JSON =
            "[\"message\",\"edited_message\",\"channel_post\",\"edited_channel_post\",\"chat_member\",\"my_chat_member\",\"chat_join_request\",\"message_reaction\",\"callback_query\"]";

    private static final long MAX_BACKOFF_MS = 60_000L;

    private final TelegramUpdateDispatcher dispatcher;
    private final UpdateFailureTracker failureTracker;
    private final RestClient restClient;
    private final BotRuntimeStateRepository runtimeStateRepository;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong nextOffset = new AtomicLong(0L);
    private volatile Thread pollerThread;
    private long consecutiveErrors;

    public TelegramPollingRunner(
            TelegramUpdateDispatcher dispatcher,
            UpdateFailureTracker failureTracker,
            RestClient.Builder restClientBuilder,
            AntiUserbotProperties properties,
            BotRuntimeStateRepository runtimeStateRepository,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.dispatcher = dispatcher;
        this.failureTracker = failureTracker;
        this.runtimeStateRepository = runtimeStateRepository;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;

        HttpClient httpClient =
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(35));

        RestClient.Builder configuredBuilder = restClientBuilder.clone().requestFactory(factory);
        this.restClient =
                TelegramBotApiClientFactory.create(
                        configuredBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        pollerThread = Thread.ofVirtual().name("telegram-getupdates-poller").start(this::pollLoop);
    }

    @Override
    public void stop() {
        running.set(false);
        Thread thread = pollerThread;
        if (thread != null) {
            thread.interrupt();
            try {
                // Let an in-flight update finish and its offset be persisted before shutdown.
                thread.join(Duration.ofSeconds(10));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private void pollLoop() {
        initializeBotSession();
        while (running.get()) {
            try {
                pollOnce(25);
                consecutiveErrors = 0;
            } catch (UpdateRetryPendingException ex) {
                sleepQuietly(backoffMs());
            } catch (HttpClientErrorException ex) {
                if (!running.get()) {
                    return;
                }
                int code = ex.getStatusCode().value();
                meterRegistry
                        .counter("telegram_api_errors_total", "code", String.valueOf(code))
                        .increment();
                long waitMs = waitAfterClientError(code, ex.getResponseBodyAsString());
                log.warn(
                        "Telegram getUpdates HTTP error status={}, backing off {}ms", code, waitMs);
                sleepQuietly(waitMs);
            } catch (Exception ex) {
                if (!running.get()) {
                    return;
                }
                meterRegistry.counter("telegram_api_errors_total", "code", "polling").increment();
                long waitMs = backoffMs();
                log.warn(
                        "Telegram getUpdates polling error, backing off {}ms: {}",
                        waitMs,
                        LogSanitizer.describe(ex));
                sleepQuietly(waitMs);
            }
        }
    }

    private long waitAfterClientError(int code, String body) {
        return switch (code) {
            case 429 -> extractRetryAfterMs(body);
            case 401, 403, 404 -> {
                // Revoked or wrong token: retrying fast only spams Telegram and the logs.
                log.error(
                        "Telegram rejected the bot token (status={}); check TELEGRAM_BOT_TOKEN",
                        code);
                yield MAX_BACKOFF_MS;
            }
            case 409 -> {
                // A webhook is set or another instance is polling with the same token.
                log.error(
                        "Telegram getUpdates conflict (409): a webhook is active or another"
                                + " poller uses this token; re-deleting webhook");
                deleteWebhookQuietly();
                yield 15_000L;
            }
            default -> backoffMs();
        };
    }

    private long backoffMs() {
        consecutiveErrors = Math.min(consecutiveErrors + 1, 10);
        return Math.min(MAX_BACKOFF_MS, 1000L << Math.min(consecutiveErrors, 6));
    }

    private void deleteWebhookQuietly() {
        try {
            restClient
                    .get()
                    .uri("/deleteWebhook?drop_pending_updates=false")
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Telegram deleteWebhook failed: {}", LogSanitizer.describe(ex));
        }
    }

    void initializeBotSession() {
        try {
            runtimeStateRepository
                    .findPollingNextOffset()
                    .ifPresent(saved -> nextOffset.accumulateAndGet(saved, Math::max));
            GetMeResponse me = restClient.get().uri("/getMe").retrieve().body(GetMeResponse.class);
            if (me != null && me.ok() && me.result() != null) {
                log.info(
                        "Telegram polling connected as @{} (botId={}) from offset={}",
                        me.result().username(),
                        me.result().id(),
                        nextOffset.get());
            }
            restClient
                    .get()
                    .uri("/deleteWebhook?drop_pending_updates=false")
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.warn(
                    "Telegram polling startup check failed (will retry in loop): {}",
                    LogSanitizer.describe(ex));
        }
    }

    int pollOnce(int timeoutSeconds) {
        long offsetBefore = nextOffset.get();
        GetUpdatesResponse response =
                restClient
                        .get()
                        .uri(
                                uriBuilder ->
                                        uriBuilder
                                                .path("/getUpdates")
                                                .queryParam("offset", offsetBefore)
                                                .queryParam("timeout", timeoutSeconds)
                                                .queryParam("allowed_updates", ALLOWED_UPDATES_JSON)
                                                .build())
                        .retrieve()
                        .body(GetUpdatesResponse.class);
        if (response == null || !response.ok() || response.result() == null) {
            return 0;
        }
        int processed = 0;
        boolean retryPending = false;
        for (TelegramUpdatePayload update : response.result()) {
            if (update.updateId() == null) {
                continue;
            }
            long updateId = update.updateId();
            try {
                dispatcher.dispatch(update);
                failureTracker.clear(updateId);
                processed++;
            } catch (RuntimeException ex) {
                if (failureTracker.recordFailure(updateId, "polling", ex)) {
                    // Keep the offset at this update so getUpdates redelivers it (and everything
                    // after it, in order) on the next poll.
                    log.warn(
                            "Failed processing polled updateId={}, will retry: {}",
                            updateId,
                            LogSanitizer.describe(ex));
                    retryPending = true;
                    break;
                }
                log.error(
                        "Giving up on polled updateId={} after repeated failures: {}",
                        updateId,
                        LogSanitizer.describe(ex));
            }
            nextOffset.accumulateAndGet(updateId + 1, Math::max);
        }
        long offsetAfter = nextOffset.get();
        if (offsetAfter > offsetBefore) {
            try {
                runtimeStateRepository.savePollingNextOffset(offsetAfter, Instant.now());
            } catch (Exception ex) {
                log.warn(
                        "Failed persisting Telegram polling offset={}: {}",
                        offsetAfter,
                        LogSanitizer.describe(ex));
            }
        }
        if (retryPending) {
            throw new UpdateRetryPendingException();
        }
        return processed;
    }

    /** Signals the loop to back off before redelivering a failed update. */
    static final class UpdateRetryPendingException extends RuntimeException {
        UpdateRetryPendingException() {
            super("Telegram update processing failed; redelivery pending", null, false, false);
        }
    }

    private long extractRetryAfterMs(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            int sec = root.path("parameters").path("retry_after").asInt(5);
            return Math.max(1, sec) * 1000L;
        } catch (Exception ignored) {
            return 5000L;
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GetMeResponse(boolean ok, BotUser result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotUser(long id, String username) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GetUpdatesResponse(boolean ok, List<TelegramUpdatePayload> result) {}
}
