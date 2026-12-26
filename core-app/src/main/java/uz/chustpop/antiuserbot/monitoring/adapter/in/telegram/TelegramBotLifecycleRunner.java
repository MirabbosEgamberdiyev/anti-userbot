package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Registers Telegram Bot API {@code setMyCommands} and (when polling is disabled and a public HTTPS
 * webhook URL is configured) {@code setWebhook} with the required {@code allowed_updates}.
 */
@Component
public class TelegramBotLifecycleRunner {

    private static final Logger log = LoggerFactory.getLogger(TelegramBotLifecycleRunner.class);
    private static final List<String> ALLOWED_UPDATES =
            List.of(
                    "message",
                    "edited_message",
                    "chat_member",
                    "my_chat_member",
                    "chat_join_request",
                    "message_reaction",
                    "callback_query");

    private final RestClient restClient;
    private final AntiUserbotProperties properties;
    private volatile boolean webhookPending;

    public TelegramBotLifecycleRunner(
            RestClient.Builder restClientBuilder, AntiUserbotProperties properties) {
        this.restClient =
                TelegramBotApiClientFactory.create(
                        restClientBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (Boolean.TRUE.equals(properties.telegram().registerBotCommands())) {
            registerCommands();
        }
        String webhookUrl = properties.telegram().webhookPublicUrl();
        if (!properties.telegram().pollingEnabled()
                && webhookUrl != null
                && !webhookUrl.isBlank()) {
            registerWebhook(webhookUrl.trim());
        }
    }

    /**
     * Until it is registered Telegram sends no updates at all, or signs them with an old secret.
     */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void retryWebhookRegistration() {
        if (webhookPending) {
            registerWebhook(properties.telegram().webhookPublicUrl().trim());
        }
    }

    void registerCommands() {
        List<Map<String, String>> commands =
                List.of(
                        cmd("start", "Bot va kuzatuv holatini ko'rish"),
                        cmd("status", "Batafsil tizim holati"),
                        cmd("help", "Admin buyruqlar ro'yxati"),
                        cmd("group", "Kuzatilayotgan guruh"),
                        cmd("set_group", "Kuzatiladigan guruhni tanlash"),
                        cmd("unlink_group", "Kuzatuvni to'xtatish"),
                        cmd("sources", "Tashqi kuzatiladigan manbalar"),
                        cmd("add_source", "Tashqi manba qo'shish"),
                        cmd("pause_source", "Manbani to'xtatish"),
                        cmd("resume_source", "Manbani tiklash"),
                        cmd("whitelist_add", "Oq ro'yxatga qo'shish"),
                        cmd("whitelist_remove", "Oq ro'yxatdan chiqarish"),
                        cmd("suspects", "Shubhali profillar ro'yxati"),
                        cmd("stats", "Oxirgi 7 kunlik statistika"),
                        cmd("digest", "24 soatlik MEDIUM hisobot"),
                        cmd("tdlib_status", "TDLib worker holati"),
                        cmd("tdlib_code", "TDLib OTP kodni yuborish"),
                        cmd("tdlib_password", "TDLib 2FA parolni yuborish"),
                        cmd("web_login", "Web Admin UI kirish kodi"));
        // Everyone who opens a private chat sees only /start and /help; the full admin menu is
        // registered for the admin chat alone (non-admins are refused by the command handler).
        setCommands(
                List.of(
                        cmd("start", "Bot haqida"),
                        cmd("help", "Bot faqat guruh ma'murlari uchun")),
                Map.of("type", "all_private_chats"));
        long adminChatId = properties.telegram().adminChatId();
        if (adminChatId != 0L) {
            setCommands(commands, Map.of("type", "chat", "chat_id", adminChatId));
        }
    }

    private void setCommands(List<Map<String, String>> commands, Map<String, Object> scope) {
        try {
            restClient
                    .post()
                    .uri("/setMyCommands")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("commands", commands, "scope", scope))
                    .retrieve()
                    .toBodilessEntity();
            log.info(
                    "Registered Telegram bot commands ({}) for scope {}",
                    commands.size(),
                    scope.get("type"));
        } catch (Exception ex) {
            log.warn("Could not register Telegram commands: {}", LogSanitizer.describe(ex));
        }
    }

    void registerWebhook(String url) {
        if (!isPublicHttpsUrl(url)) {
            log.warn("Skipping setWebhook because TELEGRAM_WEBHOOK_PUBLIC_URL is not public HTTPS");
            return;
        }
        webhookPending = true;
        try {
            restClient
                    .post()
                    .uri("/setWebhook")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(
                            Map.of(
                                    "url",
                                    url,
                                    "secret_token",
                                    properties.telegram().webhookSecretToken(),
                                    "allowed_updates",
                                    ALLOWED_UPDATES))
                    .retrieve()
                    .toBodilessEntity();
            webhookPending = false;
            log.info("Registered Telegram webhook url={}", url);
        } catch (Exception ex) {
            log.warn(
                    "Could not register Telegram webhook, trying again in a minute: {}",
                    LogSanitizer.describe(ex));
        }
    }

    private static Map<String, String> cmd(String command, String description) {
        return Map.of("command", command, "description", description);
    }

    private static boolean isPublicHttpsUrl(String url) {
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return false;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return !host.equals("localhost")
                    && !host.endsWith(".local")
                    && !host.endsWith(".internal")
                    && !host.startsWith("127.");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
