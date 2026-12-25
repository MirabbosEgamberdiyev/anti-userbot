package uz.chustpop.antiuserbot.worker.tdlib;

import it.tdlight.client.ClientInteraction;
import it.tdlight.client.InputParameter;
import it.tdlight.client.ParameterInfo;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.worker.service.PassiveExternalMessageRelay;

/**
 * Headless TDLib {@link ClientInteraction} coordinator allowing OTP codes and 2FA passwords to be
 * delivered over the protected internal HTTP API without blocking on stdin inside Docker.
 */
@Service
public class TdlibAuthCoordinator implements ClientInteraction {

    private static final Logger log = LoggerFactory.getLogger(TdlibAuthCoordinator.class);

    private final PassiveExternalMessageRelay relay;
    private final AtomicReference<CompletableFuture<String>> pendingCode = new AtomicReference<>();
    private final AtomicReference<CompletableFuture<String>> pendingPassword =
            new AtomicReference<>();

    private volatile BiConsumer<InputParameter, String> retrySender;

    public TdlibAuthCoordinator(PassiveExternalMessageRelay relay) {
        this.relay = relay;
    }

    /**
     * After a wrong code or password TDLib stays in the same state and nothing is asked again; the
     * next value goes to TDLib through this sender.
     */
    public void registerRetrySender(BiConsumer<InputParameter, String> sender) {
        retrySender = sender;
    }

    @Override
    public CompletableFuture<String> onParameterRequest(
            InputParameter parameter, ParameterInfo info) {
        if (parameter == InputParameter.ASK_CODE) {
            CompletableFuture<String> next = new CompletableFuture<>();
            CompletableFuture<String> prev = pendingCode.getAndSet(next);
            if (prev != null && !prev.isDone()) {
                prev.cancel(false);
            }
            relay.updateTdlibState("AUTH_REQUIRED", "WAIT_CODE", "Telegram OTP kod kutilmoqda");
            log.warn("TDLib requested Telegram OTP login code (waiting via internal API)");
            return next;
        }
        if (parameter == InputParameter.ASK_PASSWORD) {
            CompletableFuture<String> next = new CompletableFuture<>();
            CompletableFuture<String> prev = pendingPassword.getAndSet(next);
            if (prev != null && !prev.isDone()) {
                prev.cancel(false);
            }
            relay.updateTdlibState(
                    "AUTH_REQUIRED", "WAIT_PASSWORD", "Telegram 2FA parol kutilmoqda");
            log.warn("TDLib requested Telegram 2FA password (waiting via internal API)");
            return next;
        }
        log.warn("Unsupported headless TDLib parameter request: {}", parameter);
        return CompletableFuture.failedFuture(
                new IllegalStateException(
                        "Interactive parameter not supported in headless worker: " + parameter));
    }

    public AuthSubmissionResult submitCode(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return new AuthSubmissionResult(false, "OTP kod bo'sh bo'lmasligi kerak");
        }
        String sanitized = rawCode.replaceAll("\\s+", "");
        CompletableFuture<String> future = pendingCode.getAndSet(null);
        if (future == null || future.isDone()) {
            if (resend(InputParameter.ASK_CODE, "WAIT_CODE", sanitized)) {
                return new AuthSubmissionResult(true, "OTP kod TDLib ga qayta yuborildi");
            }
            return new AuthSubmissionResult(
                    false, "Hozir TDLib OTP kod kutmayapti (" + relay.currentAuthState() + ")");
        }
        future.complete(sanitized);
        log.info("Delivered OTP login code to pending TDLib authentication flow");
        return new AuthSubmissionResult(true, "OTP kod TDLib ga yuborildi");
    }

    public AuthSubmissionResult submitPassword(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            return new AuthSubmissionResult(false, "2FA parol bo'sh bo'lmasligi kerak");
        }
        CompletableFuture<String> future = pendingPassword.getAndSet(null);
        if (future == null || future.isDone()) {
            if (resend(InputParameter.ASK_PASSWORD, "WAIT_PASSWORD", rawPassword)) {
                return new AuthSubmissionResult(true, "2FA parol TDLib ga qayta yuborildi");
            }
            return new AuthSubmissionResult(
                    false, "Hozir TDLib 2FA parol kutmayapti (" + relay.currentAuthState() + ")");
        }
        future.complete(rawPassword);
        log.info("Delivered 2FA password to pending TDLib authentication flow");
        return new AuthSubmissionResult(true, "2FA parol TDLib ga yuborildi");
    }

    private boolean resend(InputParameter parameter, String expectedState, String value) {
        BiConsumer<InputParameter, String> sender = retrySender;
        if (sender == null || !expectedState.equals(relay.currentAuthState())) {
            return false;
        }
        sender.accept(parameter, value);
        log.info("Sent another {} answer to TDLib", parameter);
        return true;
    }

    public WorkerAuthStatus currentStatus() {
        CompletableFuture<String> code = pendingCode.get();
        CompletableFuture<String> pwd = pendingPassword.get();
        return new WorkerAuthStatus(
                relay.currentTdlibStatus(),
                relay.currentAuthState(),
                relay.currentDetail(),
                relay.trackedChatIds().size(),
                code != null && !code.isDone(),
                pwd != null && !pwd.isDone());
    }

    public record AuthSubmissionResult(boolean accepted, String message) {}

    public record WorkerAuthStatus(
            String status,
            String authState,
            String detail,
            int activeSourcesCount,
            boolean awaitingCode,
            boolean awaitingPassword) {}
}
