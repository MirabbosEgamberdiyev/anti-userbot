package uz.chustpop.antiuserbot.alerting.domain;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/**
 * Builds the "Batafsil" URL button target. Telegram rejects the whole sendMessage call (400
 * BUTTON_URL_INVALID) for non-public URLs such as {@code http://localhost:8080}, which used to make
 * every alert fail permanently; such base URLs are now skipped.
 */
public final class AdminPanelLink {

    private AdminPanelLink() {}

    public static Optional<String> memberUrl(String baseUrl, long telegramUserId) {
        if (!isPublicHttps(baseUrl)) {
            return Optional.empty();
        }
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return Optional.of(base + "/#/members/" + telegramUserId);
    }

    public static boolean isPublicHttps(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null) {
                return false;
            }
            String h = host.toLowerCase(Locale.ROOT);
            return !(h.equals("localhost")
                    || h.endsWith(".localhost")
                    || h.endsWith(".local")
                    || h.endsWith(".internal")
                    || h.endsWith(".test")
                    || h.startsWith("127.")
                    || h.startsWith("10.")
                    || h.startsWith("192.168.")
                    || h.matches("172\\.(1[6-9]|2\\d|3[01])\\..*")
                    || h.equals("0.0.0.0")
                    || h.startsWith("[")
                    || !h.contains("."));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
