package uz.chustpop.antiuserbot.worker.tdlib;

import it.tdlight.jni.TdApi;
import java.time.Duration;
import java.time.Instant;

/**
 * TDLib stays logged in while it has no connection to Telegram, and reconnects by itself; only a
 * lasting loss is worth reporting.
 */
class TelegramConnectionWatch {

    private static final Duration TOLERATED = Duration.ofMinutes(5);

    private Instant disconnectedSince;

    synchronized void onState(TdApi.ConnectionState state, Instant now) {
        // "Updating" follows a successful connection: missed messages are being received.
        if (state instanceof TdApi.ConnectionStateReady
                || state instanceof TdApi.ConnectionStateUpdating) {
            disconnectedSince = null;
        } else if (disconnectedSince == null) {
            disconnectedSince = now;
        }
    }

    synchronized boolean isLost(Instant now) {
        return disconnectedSince != null && now.isAfter(disconnectedSince.plus(TOLERATED));
    }
}
