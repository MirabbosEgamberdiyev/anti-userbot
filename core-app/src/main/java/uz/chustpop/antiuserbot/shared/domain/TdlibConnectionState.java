package uz.chustpop.antiuserbot.shared.domain;

import java.util.Locale;

/**
 * Canonical 7-state TDLib external-monitoring lifecycle shared by REST API, Web Admin Panel, and
 * Telegram Bot.
 */
public enum TdlibConnectionState {
    DISABLED,
    DISCONNECTED,
    CONNECTING,
    AWAITING_OTP,
    AWAITING_2FA,
    CONNECTED,
    ERROR;

    public static TdlibConnectionState resolve(
            boolean workerConfigured,
            boolean hasHeartbeat,
            boolean healthy,
            String rawStatus,
            String rawAuthState) {
        String st = rawStatus != null ? rawStatus.trim().toUpperCase(Locale.ROOT) : "";
        String auth = rawAuthState != null ? rawAuthState.trim().toUpperCase(Locale.ROOT) : "";
        if (!workerConfigured && !hasHeartbeat) {
            return DISABLED;
        }
        if (auth.contains("CODE") || auth.contains("PHONE")) {
            return AWAITING_OTP;
        }
        if (auth.contains("PASSWORD") || auth.contains("2FA")) {
            return AWAITING_2FA;
        }
        if ("AUTH_REQUIRED".equals(st)) {
            return AWAITING_OTP;
        }
        if ("STARTING".equals(st) || "CONNECTING".equals(st)) {
            return CONNECTING;
        }
        if ("UP".equals(st) && healthy) {
            return CONNECTED;
        }
        if ("DEGRADED".equals(st) || "ERROR".equals(st)) {
            return ERROR;
        }
        if ("DOWN".equals(st) || (hasHeartbeat && !healthy)) {
            return DISCONNECTED;
        }
        return workerConfigured ? CONNECTING : DISABLED;
    }
}
