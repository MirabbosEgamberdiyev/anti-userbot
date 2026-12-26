package uz.chustpop.antiuserbot.worker.tdlib;

import it.tdlight.Init;
import it.tdlight.Log;
import it.tdlight.Slf4JLogMessageHandler;
import it.tdlight.client.APIToken;
import it.tdlight.client.AuthenticationSupplier;
import it.tdlight.client.InputParameter;
import it.tdlight.client.Result;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.client.SimpleTelegramClientBuilder;
import it.tdlight.client.SimpleTelegramClientFactory;
import it.tdlight.client.TDLibSettings;
import it.tdlight.jni.TdApi;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ActiveSourceDto;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ExternalMessagePayload;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;
import uz.chustpop.antiuserbot.worker.service.PassiveExternalMessageRelay;

/**
 * Passive-only TDLib client that reads {@code UpdateNewMessage} and {@code UpdateMessageContent}
 * from monitored external public groups/channels. Strictly forbids sending messages, adding
 * reactions, or modifying external chats.
 */
@Component
@ConditionalOnProperty(name = "monitor-worker.tdlib.enabled", havingValue = "true")
public class TdlibPassiveMonitorClient {

    private static final Logger log = LoggerFactory.getLogger(TdlibPassiveMonitorClient.class);
    private static final int MAX_USER_CACHE = 50_000;

    private final MonitorWorkerProperties properties;
    private final PassiveExternalMessageRelay relay;
    private final TdlibAuthCoordinator authCoordinator;
    private final Map<Long, String> usernamesByUserId =
            Collections.synchronizedMap(
                    new LinkedHashMap<>(1024, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
                            return size() > MAX_USER_CACHE;
                        }
                    });
    private final SourceChatOpener chatOpener =
            new SourceChatOpener(this::send, this::handleTdError);
    private static final Duration MAX_RECONNECT_DELAY = Duration.ofMinutes(10);

    private static final Duration CONNECTION_CHECK_INTERVAL = Duration.ofMinutes(1);

    private final TelegramConnectionWatch connection = new TelegramConnectionWatch();
    private volatile boolean connectionLossReported;
    private volatile boolean tdlibReady;
    private volatile boolean shuttingDown;
    private volatile Instant floodUntil = Instant.EPOCH;
    private volatile int reconnectAttempts;
    private volatile List<ActiveSourceDto> lastSources = List.of();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofVirtual().name("tdlib-maintenance").factory());
    private SimpleTelegramClientFactory clientFactory;
    private TDLibSettings settings;
    private volatile SimpleTelegramClient client;

    public TdlibPassiveMonitorClient(
            MonitorWorkerProperties properties,
            PassiveExternalMessageRelay relay,
            TdlibAuthCoordinator authCoordinator) {
        this.properties = properties;
        this.relay = relay;
        this.authCoordinator = authCoordinator;
    }

    @PostConstruct
    public void start() throws Exception {
        var td = properties.tdlib();
        if (td.apiId() <= 0 || td.apiHash() == null || td.apiHash().isBlank()) {
            relay.updateTdlibState(
                    "DEGRADED", "MISCONFIGURED", "TDLIB_API_ID yoki TDLIB_API_HASH kiritilmagan");
            log.error("TDLib enabled but apiId/apiHash are missing");
            return;
        }
        if (td.phoneNumber() == null || td.phoneNumber().isBlank()) {
            relay.updateTdlibState(
                    "AUTH_REQUIRED",
                    "WAIT_PHONE_NUMBER",
                    "TDLIB_PHONE_NUMBER kiritilmagan (.env da sozlang)");
            log.warn("TDLib enabled without TDLIB_PHONE_NUMBER; passive worker paused");
            return;
        }

        Init.init();
        Log.setLogMessageHandler(1, new Slf4JLogMessageHandler());

        APIToken apiToken = new APIToken(td.apiId(), td.apiHash());
        settings = TDLibSettings.create(apiToken);
        Path sessionPath = Path.of(td.sessionDir());
        settings.setDatabaseDirectoryPath(sessionPath.resolve("data"));
        settings.setDownloadedFilesDirectoryPath(sessionPath.resolve("downloads"));

        clientFactory = new SimpleTelegramClientFactory();
        relay.registerSourcesUpdatedListener(this::ensureSourcesOpened);
        relay.registerUnopenedSources(chatOpener::unopenedChatIds);
        authCoordinator.registerRetrySender(this::sendAuthAnswer);
        buildClient();
        scheduler.scheduleWithFixedDelay(
                this::reportConnectionLoss,
                CONNECTION_CHECK_INTERVAL.toSeconds(),
                CONNECTION_CHECK_INTERVAL.toSeconds(),
                TimeUnit.SECONDS);
        log.info("TDLib passive monitor client initialized with headless auth coordinator");
    }

    private synchronized void buildClient() {
        SimpleTelegramClientBuilder builder = clientFactory.builder(settings);
        builder.setClientInteraction(authCoordinator);
        builder.addUpdateHandler(TdApi.UpdateAuthorizationState.class, this::onAuthState);
        builder.addUpdateHandler(
                TdApi.UpdateConnectionState.class, u -> connection.onState(u.state, Instant.now()));
        builder.addUpdateHandler(TdApi.UpdateUser.class, this::onUserUpdate);
        builder.addUpdateHandler(
                TdApi.UpdateSupergroup.class, u -> chatOpener.onAccessChanged(u.supergroup));
        builder.addUpdateHandler(
                TdApi.UpdateBasicGroup.class, u -> chatOpener.onAccessChanged(u.basicGroup));
        builder.addUpdateHandler(TdApi.UpdateNewMessage.class, this::onNewMessage);
        builder.addUpdateHandler(TdApi.UpdateMessageContent.class, this::onMessageEdited);
        AuthenticationSupplier<?> authSupplier =
                AuthenticationSupplier.user(properties.tdlib().phoneNumber());
        chatOpener.forgetAll();
        client = builder.build(authSupplier);
    }

    private void reportConnectionLoss() {
        boolean lost = tdlibReady && connection.isLost(Instant.now());
        if (lost == connectionLossReported) {
            return;
        }
        connectionLossReported = lost;
        if (lost) {
            log.warn("TDLib has had no connection to Telegram for minutes");
            relay.updateTdlibState("DOWN", "READY", "Telegram bilan aloqa yo'q");
        } else if (tdlibReady) {
            relay.updateTdlibState("UP", "READY", "TDLib aktiv kuzatuv rejimida");
        }
    }

    /** The only way requests reach TDLib: read-only functions, enforced by the guard. */
    private <R extends TdApi.Object> void send(
            TdApi.Function<R> function, it.tdlight.client.GenericResultHandler<R> handler) {
        PassiveTdlibGuard.requirePassive(function);
        SimpleTelegramClient current = client;
        if (current != null) {
            current.send(function, handler);
        }
    }

    /** The login is the one non-passive thing the worker does, always on an admin's command. */
    private void sendAuthAnswer(InputParameter parameter, String value) {
        SimpleTelegramClient current = client;
        if (current == null) {
            return;
        }
        if (parameter == InputParameter.ASK_CODE) {
            current.send(
                    new TdApi.CheckAuthenticationCode(value),
                    result -> onAuthAnswer(current, "WAIT_CODE", result));
        } else {
            current.send(
                    new TdApi.CheckAuthenticationPassword(value),
                    result -> onAuthAnswer(current, "WAIT_PASSWORD", result));
        }
    }

    private void onAuthAnswer(SimpleTelegramClient current, String state, Result<TdApi.Ok> result) {
        if (!result.isError()) {
            return;
        }
        String reason = result.getError().message;
        log.warn("TDLib refused the login answer: {}", reason);
        relay.updateTdlibState("AUTH_REQUIRED", state, "Qabul qilinmadi: " + reason);
        if (reason != null && reason.contains("EXPIRED")) {
            // Only a new login attempt makes Telegram send a new code; closing starts one.
            current.sendClose();
        }
    }

    /**
     * The session was closed (logged out, revoked on another device, fatal error): rebuild the
     * client with backoff so the auth flow (OTP via /tdlib_code) can start again.
     */
    private void scheduleReconnect() {
        if (shuttingDown) {
            return;
        }
        int attempt = Math.min(reconnectAttempts++, 6);
        long delaySeconds = Math.min(MAX_RECONNECT_DELAY.toSeconds(), 15L * (1L << attempt));
        log.warn("TDLib session closed; rebuilding client in {}s", delaySeconds);
        scheduler.schedule(
                () -> {
                    if (shuttingDown) {
                        return;
                    }
                    try {
                        buildClient();
                    } catch (RuntimeException ex) {
                        log.error("TDLib client rebuild failed: {}", ex.getMessage());
                        relay.updateTdlibState("DOWN", "CLOSED", "TDLib qayta ulanmadi");
                        scheduleReconnect();
                    }
                },
                delaySeconds,
                TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        shuttingDown = true;
        tdlibReady = false;
        scheduler.shutdownNow();
        if (client != null) {
            try {
                client.close();
            } catch (Exception ex) {
                log.warn("Error closing TDLib client: {}", ex.getMessage());
            }
        }
        if (clientFactory != null) {
            try {
                clientFactory.close();
            } catch (Exception ex) {
                log.warn("Error closing TDLib factory: {}", ex.getMessage());
            }
        }
    }

    private void onAuthState(TdApi.UpdateAuthorizationState update) {
        TdApi.AuthorizationState state = update.authorizationState;
        if (state instanceof TdApi.AuthorizationStateReady) {
            tdlibReady = true;
            reconnectAttempts = 0;
            relay.updateTdlibState("UP", "READY", "TDLib aktiv kuzatuv rejimida");
            log.info("TDLib authorization ready");
            send(new TdApi.LoadChats(new TdApi.ChatListMain(), 100), ignored -> {});
            scheduler.execute(relay::refreshActiveSources);
        } else if (state instanceof TdApi.AuthorizationStateWaitCode) {
            tdlibReady = false;
            relay.updateTdlibState("AUTH_REQUIRED", "WAIT_CODE", "OTP kod kutilmoqda");
        } else if (state instanceof TdApi.AuthorizationStateWaitPassword) {
            tdlibReady = false;
            relay.updateTdlibState("AUTH_REQUIRED", "WAIT_PASSWORD", "2FA parol kutilmoqda");
        } else if (state instanceof TdApi.AuthorizationStateWaitPhoneNumber) {
            tdlibReady = false;
            relay.updateTdlibState(
                    "AUTH_REQUIRED", "WAIT_PHONE_NUMBER", "Telefon raqami kutilmoqda");
        } else if (state instanceof TdApi.AuthorizationStateLoggingOut) {
            tdlibReady = false;
            relay.updateTdlibState("DOWN", "LOGGING_OUT", "TDLib sessiyasi yopilmoqda");
        } else if (state instanceof TdApi.AuthorizationStateClosed) {
            tdlibReady = false;
            relay.updateTdlibState("DOWN", "CLOSED", "TDLib sessiyasi yopildi, qayta ulanmoqda");
            scheduleReconnect();
        }
    }

    private void onUserUpdate(TdApi.UpdateUser update) {
        if (update.user == null || update.user.usernames == null) {
            return;
        }
        String activeUsername = update.user.usernames.editableUsername;
        if (activeUsername != null && !activeUsername.isBlank()) {
            usernamesByUserId.put(update.user.id, activeUsername);
        }
    }

    private void ensureSourcesOpened(List<ActiveSourceDto> sources) {
        lastSources = List.copyOf(sources);
        if (!tdlibReady || client == null || Instant.now().isBefore(floodUntil)) {
            return;
        }
        chatOpener.openMissing(sources);
    }

    private void handleTdError(String op, TdApi.Error error) {
        if (error == null) {
            return;
        }
        String msg = error.message != null ? error.message : "unknown";
        if (error.code == 420 || error.code == 429 || msg.contains("FLOOD_WAIT")) {
            long waitSeconds = Math.max(1L, PassiveTdlibGuard.floodWaitSeconds(error));
            floodUntil = Instant.now().plusSeconds(waitSeconds);
            relay.updateTdlibState(
                    "DEGRADED", "READY", "TDLib FLOOD_WAIT " + waitSeconds + "s (" + op + ")");
            scheduler.schedule(this::recoverFromFloodWait, waitSeconds + 1, TimeUnit.SECONDS);
        }
        log.warn("TDLib {} failed code={} message={}", op, error.code, msg);
    }

    /** After FLOOD_WAIT expires: back to UP and retry opening the sources that failed. */
    private void recoverFromFloodWait() {
        if (shuttingDown || !tdlibReady || Instant.now().isBefore(floodUntil)) {
            return;
        }
        relay.updateTdlibState("UP", "READY", "TDLib aktiv kuzatuv rejimida");
        ensureSourcesOpened(lastSources);
    }

    private void onNewMessage(TdApi.UpdateNewMessage update) {
        TdApi.Message msg = update.message;
        if (msg == null) {
            return;
        }
        ActiveSourceDto source = relay.findTrackedSource(msg.chatId);
        if (source == null) {
            return;
        }
        String text = extractText(msg.content);
        if (text == null || text.isBlank()) {
            return;
        }
        relay.onIncomingExternalMessage(toPayload(msg, source, text, false));
    }

    private ExternalMessagePayload toPayload(
            TdApi.Message msg, ActiveSourceDto source, String text, boolean edited) {
        Long authorId = null;
        String authorUsername = null;
        if (msg.senderId instanceof TdApi.MessageSenderUser userSender) {
            authorId = userSender.userId;
            authorUsername = usernamesByUserId.get(authorId);
        }
        Long forwardOriginUserId = null;
        Long forwardOriginChatId = null;
        if (msg.forwardInfo != null && msg.forwardInfo.origin != null) {
            TdApi.MessageOrigin origin = msg.forwardInfo.origin;
            if (origin instanceof TdApi.MessageOriginUser u) {
                forwardOriginUserId = u.senderUserId;
            } else if (origin instanceof TdApi.MessageOriginChat c) {
                forwardOriginChatId = c.senderChatId;
            } else if (origin instanceof TdApi.MessageOriginChannel ch) {
                forwardOriginChatId = ch.chatId;
            }
        }

        // TDLib message ids are Bot API ids shifted left by 20 bits.
        long botApiMessageId = msg.id >> 20;
        String messageLink = buildMessageLink(source.username(), msg.chatId, botApiMessageId);
        // For an edit the copy happened at edit time, which is what leak delays are measured to.
        long epochSecond = edited && msg.editDate > 0 ? msg.editDate : msg.date;
        return new ExternalMessagePayload(
                msg.chatId,
                botApiMessageId,
                authorId,
                authorUsername,
                messageLink,
                text,
                Instant.ofEpochSecond(epochSecond),
                forwardOriginUserId,
                forwardOriginChatId,
                edited);
    }

    /**
     * An edit only carries the new content; the full message (author, forward origin, edit time) is
     * read with GetMessage so the edit is attributed like a new message.
     */
    private void onMessageEdited(TdApi.UpdateMessageContent update) {
        ActiveSourceDto source = relay.findTrackedSource(update.chatId);
        if (source == null) {
            return;
        }
        String text = extractText(update.newContent);
        if (text == null || text.isBlank()) {
            return;
        }
        send(
                new TdApi.GetMessage(update.chatId, update.messageId),
                res -> {
                    if (res.isError()) {
                        handleTdError("GetMessage", res.getError());
                        return;
                    }
                    TdApi.Message full = res.get();
                    if (full != null) {
                        relay.onIncomingExternalMessage(toPayload(full, source, text, true));
                    }
                });
    }

    private static String extractText(TdApi.MessageContent content) {
        if (content instanceof TdApi.MessageText mt && mt.text != null) {
            return mt.text.text;
        }
        if (content instanceof TdApi.MessagePhoto mp && mp.caption != null) {
            return mp.caption.text;
        }
        if (content instanceof TdApi.MessageVideo mv && mv.caption != null) {
            return mv.caption.text;
        }
        if (content instanceof TdApi.MessageDocument md && md.caption != null) {
            return md.caption.text;
        }
        if (content instanceof TdApi.MessageAudio ma && ma.caption != null) {
            return ma.caption.text;
        }
        if (content instanceof TdApi.MessageAnimation man && man.caption != null) {
            return man.caption.text;
        }
        return null;
    }

    private static String buildMessageLink(String username, long chatId, long messageId) {
        if (username != null && !username.isBlank()) {
            return "https://t.me/" + username + "/" + messageId;
        }
        String raw = String.valueOf(chatId);
        if (raw.startsWith("-100")) {
            return "https://t.me/c/" + raw.substring(4) + "/" + messageId;
        }
        return "https://t.me/c/" + Math.abs(chatId) + "/" + messageId;
    }
}
