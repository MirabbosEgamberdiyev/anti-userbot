package uz.chustpop.antiuserbot.shared.domain;

import java.util.Optional;
import java.util.UUID;

public interface CallbackTokenService {

    String sign(UUID alertId, CallbackAction action);

    Optional<VerifiedCallback> verify(String callbackData);

    /**
     * Signs a generic admin-bot callback (version 2): {@code 2 + action + payload + sig22}. The
     * payload must be short ASCII without the separator; the result never exceeds Telegram's
     * 64-byte callback_data limit.
     */
    String signAdminCallback(char action, String payload);

    Optional<AdminCallback> verifyAdminCallback(String callbackData);

    /** True when the data looks like an alert moderation token (version 1). */
    static boolean isModerationToken(String callbackData) {
        return callbackData != null && !callbackData.isEmpty() && callbackData.charAt(0) == '1';
    }

    /** True when the data looks like an admin-bot token (version 2). */
    static boolean isAdminToken(String callbackData) {
        return callbackData != null && !callbackData.isEmpty() && callbackData.charAt(0) == '2';
    }

    record AdminCallback(char action, String payload) {}

    enum CallbackAction {
        BAN('B'),
        UNBAN('U'),
        WATCH('W'),
        FALSE_POSITIVE('F');

        private final char code;

        CallbackAction(char code) {
            this.code = code;
        }

        public char code() {
            return code;
        }

        public static Optional<CallbackAction> fromCode(char c) {
            for (CallbackAction action : values()) {
                if (action.code == c) {
                    return Optional.of(action);
                }
            }
            return Optional.empty();
        }
    }

    record VerifiedCallback(UUID alertId, CallbackAction action) {}
}
