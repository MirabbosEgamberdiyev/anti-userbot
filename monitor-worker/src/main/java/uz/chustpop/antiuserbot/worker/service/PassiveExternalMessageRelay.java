package uz.chustpop.antiuserbot.worker.service;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ActiveSourceDto;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ExternalMessagePayload;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;

/**
 * Relays messages observed by the passive TDLib client to core-app.
 *
 * <p>The TDLib update thread only enqueues (it never blocks on HTTP); a scheduled drain forwards
 * the queue in order. While core-app is unreachable the messages stay queued (bounded by {@link
 * #MAX_QUEUE}); a message core-app rejects as invalid (4xx other than auth/rate limit) is dropped
 * so it cannot block the queue. On shutdown the queue is written to a spool file in the session
 * directory and loaded again on start, so a restart during a core-app outage loses nothing.
 */
@Service
public class PassiveExternalMessageRelay {

    private static final Logger log = LoggerFactory.getLogger(PassiveExternalMessageRelay.class);
    static final int MAX_QUEUE = 10_000;
    private static final int MAX_PER_DRAIN = 500;
    private static final String SPOOL_FILE = "relay-spool.jsonl";
    private static final String SOURCES_FILE = "active-sources.json";

    private final CoreAppHttpClient coreClient;
    private final MonitorWorkerProperties properties;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper spoolMapper =
            JsonMapper.builder()
                    // A file written by an older version may lack newer fields.
                    .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .build();
    private final AtomicReference<Map<Long, ActiveSourceDto>> activeSourcesRef =
            new AtomicReference<>(Map.of());
    private final LinkedBlockingDeque<ExternalMessagePayload> queue =
            new LinkedBlockingDeque<>(MAX_QUEUE);
    private final AtomicReference<String> tdlibStatus;
    private final AtomicReference<String> tdlibAuthState;
    private final AtomicReference<String> tdlibDetail;
    private final AtomicReference<Consumer<List<ActiveSourceDto>>> sourcesUpdatedListener =
            new AtomicReference<>();
    private volatile Supplier<Set<Long>> unopenedSources = Set::of;
    // Heartbeats triggered by TDLib state changes run here, never on the TDLib callback thread.
    private final ExecutorService heartbeatExecutor =
            Executors.newSingleThreadExecutor(
                    Thread.ofVirtual().name("worker-heartbeat").factory());
    private final Object drainLock = new Object();

    public PassiveExternalMessageRelay(
            CoreAppHttpClient coreClient,
            MonitorWorkerProperties properties,
            MeterRegistry meterRegistry) {
        this.coreClient = coreClient;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.tdlibStatus =
                new AtomicReference<>(properties.tdlib().enabled() ? "STARTING" : "DEGRADED");
        this.tdlibAuthState =
                new AtomicReference<>(properties.tdlib().enabled() ? "INITIALIZING" : "DISABLED");
        this.tdlibDetail =
                new AtomicReference<>(
                        properties.tdlib().enabled()
                                ? "TDLib ishga tushmoqda"
                                : "TDLIB_ENABLED=false");
        meterRegistry.gauge("worker_relay_queue_size", queue, LinkedBlockingDeque::size);
        // Registered at 0 so dashboards and alerts see the series before the first message.
        meterRegistry.counter("worker_messages_forwarded_total");
        meterRegistry.counter("worker_messages_rejected_total");
        meterRegistry.counter("worker_messages_dropped_total");
        loadSpool();
        loadSources();
    }

    public void updateTdlibStatus(String status) {
        tdlibStatus.set(status);
    }

    public void updateTdlibState(String status, String authState, String detail) {
        tdlibStatus.set(status);
        tdlibAuthState.set(authState);
        tdlibDetail.set(detail);
        try {
            heartbeatExecutor.execute(this::pushHeartbeatQuietly);
        } catch (RuntimeException ex) {
            log.debug("Immediate heartbeat push skipped: {}", ex.getMessage());
        }
    }

    private void pushHeartbeatQuietly() {
        try {
            coreClient.sendHeartbeat(
                    properties.workerId(),
                    tdlibStatus.get(),
                    activeSourcesRef.get().size(),
                    tdlibAuthState.get(),
                    tdlibDetail.get(),
                    unopenedSources.get());
        } catch (Exception ex) {
            log.debug("Immediate heartbeat push skipped: {}", ex.getMessage());
        }
    }

    public String currentTdlibStatus() {
        return tdlibStatus.get();
    }

    public String currentAuthState() {
        return tdlibAuthState.get();
    }

    public String currentDetail() {
        return tdlibDetail.get();
    }

    public void registerSourcesUpdatedListener(Consumer<List<ActiveSourceDto>> listener) {
        sourcesUpdatedListener.set(listener);
    }

    /** Heartbeats name the sources that cannot be opened, so that admins hear about them. */
    public void registerUnopenedSources(Supplier<Set<Long>> supplier) {
        unopenedSources = supplier;
    }

    public Set<Long> trackedChatIds() {
        return activeSourcesRef.get().keySet();
    }

    public ActiveSourceDto findTrackedSource(long chatId) {
        return activeSourcesRef.get().get(chatId);
    }

    public int queuedMessages() {
        return queue.size();
    }

    /** Called on the TDLib update thread: enqueue only, never block on HTTP. */
    public void onIncomingExternalMessage(ExternalMessagePayload payload) {
        if (!activeSourcesRef.get().containsKey(payload.sourceChatId())) {
            return;
        }
        if (!queue.offerLast(payload)) {
            meterRegistry.counter("worker_messages_dropped_total").increment();
            log.error(
                    "Relay queue full ({} messages), dropping external message from"
                            + " sourceChatId={}",
                    MAX_QUEUE,
                    payload.sourceChatId());
        }
    }

    @Scheduled(fixedDelayString = "${monitor-worker.relay-drain-interval-ms:1000}")
    public void drainQueue() {
        synchronized (drainLock) {
            int processed = 0;
            while (processed < MAX_PER_DRAIN) {
                ExternalMessagePayload pending = queue.peekFirst();
                if (pending == null) {
                    return;
                }
                try {
                    coreClient.forwardExternalMessage(pending);
                    queue.pollFirst();
                    meterRegistry.counter("worker_messages_forwarded_total").increment();
                    processed++;
                } catch (RestClientResponseException ex) {
                    int code = ex.getStatusCode().value();
                    if (isPermanentRejection(code)) {
                        queue.pollFirst();
                        meterRegistry.counter("worker_messages_rejected_total").increment();
                        log.warn(
                                "Core-app rejected external message sourceChatId={} status={};"
                                        + " dropped",
                                pending.sourceChatId(),
                                code);
                        continue;
                    }
                    if (code == 401 || code == 403) {
                        log.error(
                                "Core-app refused the internal secret (status={}); check"
                                        + " INTERNAL_API_SECRET on both services",
                                code);
                    } else {
                        log.warn("Core-app forward failed status={}, will retry", code);
                    }
                    return;
                } catch (Exception ex) {
                    log.warn("Core-app unreachable, {} message(s) queued", queue.size());
                    return;
                }
            }
        }
    }

    /** Kept for callers that drained the old retry queue explicitly. */
    public void drainRetryQueue() {
        drainQueue();
    }

    private static boolean isPermanentRejection(int status) {
        return status >= 400 && status < 500 && status != 401 && status != 403 && status != 429;
    }

    @Scheduled(fixedDelayString = "${monitor-worker.tdlib.source-refresh-interval-ms:60000}")
    public void refreshActiveSources() {
        try {
            List<ActiveSourceDto> latest = coreClient.fetchActiveSources();
            Map<Long, ActiveSourceDto> next = new HashMap<>(latest.size());
            for (ActiveSourceDto src : latest) {
                next.put(src.telegramChatId(), src);
            }
            Map<Long, ActiveSourceDto> previous = activeSourcesRef.getAndSet(Map.copyOf(next));
            if (!previous.equals(next)) {
                saveSources(latest);
            }
            notifySourcesListener(latest);
        } catch (Exception ex) {
            log.warn("Failed refreshing active sources from core-app: {}", ex.getMessage());
            // The chats known from before the restart are watched even while core-app is down.
            notifySourcesListener(List.copyOf(activeSourcesRef.get().values()));
        }
    }

    private void notifySourcesListener(List<ActiveSourceDto> sources) {
        Consumer<List<ActiveSourceDto>> listener = sourcesUpdatedListener.get();
        if (listener == null) {
            return;
        }
        try {
            listener.accept(sources);
        } catch (RuntimeException ex) {
            log.warn("Opening the source chats failed: {}", ex.getMessage());
        }
    }

    private void saveSources(List<ActiveSourceDto> sources) {
        Path file = sourcesPath();
        try {
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(SOURCES_FILE + ".tmp");
            spoolMapper.writeValue(temporary.toFile(), sources);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | JacksonException ex) {
            log.warn("Could not remember the active sources: {}", ex.getMessage());
        }
    }

    /** Without this every message would be ignored until core-app answers after a restart. */
    private void loadSources() {
        Path file = sourcesPath();
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            Map<Long, ActiveSourceDto> known = new HashMap<>();
            for (ActiveSourceDto source :
                    spoolMapper.readValue(file.toFile(), ActiveSourceDto[].class)) {
                known.put(source.telegramChatId(), source);
            }
            activeSourcesRef.set(Map.copyOf(known));
        } catch (RuntimeException ex) {
            log.warn("Could not read the remembered sources: {}", ex.getMessage());
        }
    }

    private Path sourcesPath() {
        return Path.of(properties.tdlib().sessionDir()).resolve(SOURCES_FILE);
    }

    @Scheduled(fixedDelayString = "${monitor-worker.tdlib.heartbeat-interval-ms:30000}")
    public void sendHeartbeatAndDrainRetries() {
        drainQueue();
        try {
            coreClient.sendHeartbeat(
                    properties.workerId(),
                    tdlibStatus.get(),
                    activeSourcesRef.get().size(),
                    tdlibAuthState.get(),
                    tdlibDetail.get(),
                    unopenedSources.get());
        } catch (Exception ex) {
            log.warn("Failed sending heartbeat to core-app: {}", ex.getMessage());
        }
    }

    /** Writes undelivered messages to the spool file so a restart does not lose them. */
    @PreDestroy
    public void persistQueue() {
        heartbeatExecutor.shutdown();
        try {
            heartbeatExecutor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        List<ExternalMessagePayload> pending = new ArrayList<>();
        queue.drainTo(pending);
        if (pending.isEmpty()) {
            return;
        }
        Path spool = spoolPath();
        try {
            Files.createDirectories(spool.getParent());
            try (BufferedWriter writer =
                    Files.newBufferedWriter(
                            spool,
                            StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND)) {
                for (ExternalMessagePayload payload : pending) {
                    writer.write(spoolMapper.writeValueAsString(payload));
                    writer.newLine();
                }
            }
            log.info(
                    "Spooled {} undelivered external message(s) for the next start",
                    pending.size());
        } catch (IOException | JacksonException ex) {
            meterRegistry.counter("worker_messages_dropped_total").increment(pending.size());
            log.error(
                    "Could not spool {} undelivered message(s): {}",
                    pending.size(),
                    ex.getMessage());
        }
    }

    private void loadSpool() {
        Path spool = spoolPath();
        if (!Files.isRegularFile(spool)) {
            return;
        }
        int loaded = 0;
        try {
            for (String line : Files.readAllLines(spool, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                ExternalMessagePayload payload =
                        spoolMapper.readValue(line, ExternalMessagePayload.class);
                if (queue.offerLast(payload)) {
                    loaded++;
                } else {
                    meterRegistry.counter("worker_messages_dropped_total").increment();
                }
            }
            Files.delete(spool);
            log.info("Loaded {} spooled external message(s)", loaded);
        } catch (IOException | RuntimeException ex) {
            log.error("Could not read relay spool file: {}", ex.getMessage());
        }
    }

    private Path spoolPath() {
        return Path.of(properties.tdlib().sessionDir()).resolve(SPOOL_FILE);
    }
}
