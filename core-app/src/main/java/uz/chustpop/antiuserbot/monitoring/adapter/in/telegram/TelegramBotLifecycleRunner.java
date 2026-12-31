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
                    "channel_post",
                    "edited_channel_post",
                    "chat_member",
                    "my_chat_member",
                    "chat_join_request",
                    "message_reaction",
                    "callback_query");

    static final String SHORT_DESCRIPTION =
            "Guruh va kanallarda e'lon o'g'rilari va shubhali akkauntlarni dalil bilan aniqlovchi"
                    + " himoya boti. Avtomatik bloklamaydi.";

    static final String FULL_DESCRIPTION =
            "🛡 PosbonOnlineBot — Telegram guruh va kanallar uchun himoya tizimi.\n\n"
                    + "• E'lonlarni soniyalar ichida boshqa guruh/kanallarga ko'chiruvchi yashirin"
                    + " akkauntlarni dalillar bilan aniqlaydi.\n"
                    + "• Ommaviy kirish to'lqinlari va soxta profillarni nazorat qiladi.\n"
                    + "• Guruhga yozmaydi, xabar o'chirmaydi va HECH QACHON avtomatik bloklamaydi.\n"
                    + "• Barcha boshqaruv qulay tugmalar va Web Boshqaruv Paneli orqali amalga"
                    + " oshiriladi.\n\n"
                    + "Boshlash uchun /start tugmasini bosing.";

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
            registerProfileDescriptions();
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
                        cmd("start", "Boshqaruv markazi (tugmali menyu)"),
                        cmd("group", "Kuzatilayotgan guruh va kanallar"),
                        cmd("sources", "Tashqi kuzatiladigan manbalar"),
                        cmd("suspects", "Shubhali profillar ro'yxati"),
                        cmd("stats", "Statistika va tahlil"),
                        cmd("digest", "24 soatlik o'rta xavf hisoboti"),
                        cmd("whitelist", "Oq ro'yxat boshqaruvi"),
                        cmd("web_login", "Web Admin Panel kirish kodi"),
                        cmd("tdlib_status", "TDLib worker holati"),
                        cmd("cancel", "Joriy kiritishni bekor qilish"),
                        cmd("help", "Yo'riqnoma va barcha buyruqlar"));
        List<Map<String, String>> publicCommands =
                List.of(
                        cmd("start", "Bot haqida va guruhga ulash"),
                        cmd("help", "Qanday ishlaydi?"));
        // Overwrite default scope explicitly so stale legacy commands never leak to public users,
        // keep all_private_chats minimal, hide commands in group chats, and register the full
        // admin menu for the authorized admin chat alone.
        setCommands(publicCommands, Map.of("type", "default"));
        setCommands(publicCommands, Map.of("type", "all_private_chats"));
        setCommands(List.of(), Map.of("type", "all_group_chats"));
        long adminChatId = properties.telegram().adminChatId();
        if (adminChatId != 0L) {
            setCommands(commands, Map.of("type", "chat", "chat_id", adminChatId));
        }
    }

    void registerProfileDescriptions() {
        postBotProfile("/setMyShortDescription", Map.of("short_description", SHORT_DESCRIPTION));
        postBotProfile("/setMyDescription", Map.of("description", FULL_DESCRIPTION));
    }

    private void postBotProfile(String endpoint, Map<String, Object> body) {
        try {
            restClient
                    .post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            log.info("Updated Telegram bot profile via {}", endpoint);
        } catch (Exception ex) {
            log.warn(
                    "Could not update Telegram bot profile via {}: {}",
                    endpoint,
                    LogSanitizer.describe(ex));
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
