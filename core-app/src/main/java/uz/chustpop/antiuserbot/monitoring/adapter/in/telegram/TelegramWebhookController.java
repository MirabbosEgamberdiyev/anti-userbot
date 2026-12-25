package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Telegram webhook endpoint. A failed update is answered with 500 so that Telegram redelivers it
 * (processing is idempotent per {@code update_id}); after {@link UpdateFailureTracker#MAX_ATTEMPTS}
 * failures of the same update it is acknowledged with 200 so a poison update cannot block the queue
 * forever. Failures caused by a database outage are not counted.
 */
@RestController
@RequestMapping("/telegram")
public class TelegramWebhookController {

    private static final Logger log = LoggerFactory.getLogger(TelegramWebhookController.class);
    private static final String SECRET_HEADER = "X-Telegram-Bot-Api-Secret-Token";

    private final TelegramUpdateDispatcher dispatcher;
    private final AntiUserbotProperties properties;
    private final UpdateFailureTracker failureTracker;

    public TelegramWebhookController(
            TelegramUpdateDispatcher dispatcher,
            AntiUserbotProperties properties,
            UpdateFailureTracker failureTracker) {
        this.dispatcher = dispatcher;
        this.properties = properties;
        this.failureTracker = failureTracker;
    }

    @PostMapping("/webhook")
    public ResponseEntity<Void> handleWebhook(
            @RequestHeader(value = SECRET_HEADER, required = false) String secretToken,
            @RequestBody(required = false) TelegramUpdatePayload payload) {
        if (!isSecretValid(secretToken)) {
            log.warn("Rejected Telegram webhook with invalid or missing secret token");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (payload == null || payload.updateId() == null) {
            return ResponseEntity.badRequest().build();
        }

        try {
            dispatcher.dispatch(payload);
            failureTracker.clear(payload.updateId());
            return ResponseEntity.ok().build();
        } catch (RuntimeException ex) {
            boolean retry = failureTracker.recordFailure(payload.updateId(), "webhook", ex);
            log.error(
                    "Failed processing Telegram updateId={} (redeliver={}): {}",
                    payload.updateId(),
                    retry,
                    LogSanitizer.describe(ex));
            return retry
                    ? ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build()
                    : ResponseEntity.ok().build();
        }
    }

    private boolean isSecretValid(String provided) {
        String expected = properties.telegram().webhookSecretToken();
        if (provided == null || expected == null || expected.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }
}
