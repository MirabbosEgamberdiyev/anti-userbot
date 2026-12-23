package uz.chustpop.antiuserbot.worker.tdlib;

import it.tdlight.jni.TdApi;
import java.util.Set;

/**
 * Enforces that the worker only ever sends read-only TDLib requests (Telegram ToS: the personal
 * account is a passive observer). Anything that could post, forward, react, join, mark as read or
 * change a chat is refused before it reaches TDLib.
 */
public final class PassiveTdlibGuard {

    private static final Set<Class<?>> ALLOWED =
            Set.of(
                    TdApi.LoadChats.class,
                    TdApi.SearchPublicChat.class,
                    TdApi.OpenChat.class,
                    TdApi.GetChat.class,
                    TdApi.GetMessage.class,
                    TdApi.GetUser.class);

    private PassiveTdlibGuard() {}

    public static boolean isAllowed(TdApi.Function<?> function) {
        return function != null && ALLOWED.contains(function.getClass());
    }

    public static void requirePassive(TdApi.Function<?> function) {
        if (!isAllowed(function)) {
            throw new IllegalStateException(
                    "Refused non-passive TDLib request: "
                            + (function == null ? "null" : function.getClass().getSimpleName()));
        }
    }

    /** Seconds from a FLOOD_WAIT error ("FLOOD_WAIT_37" or "Too Many Requests: retry after 37"). */
    public static long floodWaitSeconds(TdApi.Error error) {
        if (error == null || error.message == null) {
            return 0L;
        }
        String digits = error.message.replaceAll("^.*?(\\d+)\\D*$", "$1");
        if (!digits.matches("\\d+")) {
            return error.code == 420 || error.code == 429 ? 60L : 0L;
        }
        return Math.min(Long.parseLong(digits), 86_400L);
    }
}
