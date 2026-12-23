package uz.chustpop.antiuserbot.admin.adapter.out.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

@Component
public class TelegramPublicChatLookupClient implements TelegramPublicChatLookupPort {

    private static final Logger log = LoggerFactory.getLogger(TelegramPublicChatLookupClient.class);

    private final RestClient restClient;

    public TelegramPublicChatLookupClient(
            RestClient.Builder restClientBuilder, AntiUserbotProperties properties) {
        this.restClient =
                TelegramBotApiClientFactory.create(
                        restClientBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
    }

    @Override
    public Optional<PublicChatInfo> lookupPublicChat(String usernameOrHandle) {
        if (usernameOrHandle == null || usernameOrHandle.isBlank()) {
            return Optional.empty();
        }
        String cleaned = usernameOrHandle.trim();
        if (cleaned.startsWith("https://t.me/") || cleaned.startsWith("http://t.me/")) {
            cleaned = cleaned.substring(cleaned.indexOf("t.me/") + 5);
        } else if (cleaned.startsWith("t.me/")) {
            cleaned = cleaned.substring(5);
        }
        if (cleaned.startsWith("+") || cleaned.isBlank()) {
            return Optional.empty();
        }
        String queryHandle = cleaned.startsWith("@") ? cleaned : "@" + cleaned;
        try {
            GetChatResponse response =
                    restClient
                            .get()
                            .uri(
                                    uriBuilder ->
                                            uriBuilder
                                                    .path("/getChat")
                                                    .queryParam("chat_id", queryHandle)
                                                    .build())
                            .retrieve()
                            .body(GetChatResponse.class);
            if (response == null || !response.ok() || response.result() == null) {
                return Optional.empty();
            }
            ChatResult chat = response.result();
            String sourceType = mapSourceType(chat.type());
            String title =
                    chat.title() != null && !chat.title().isBlank() ? chat.title() : queryHandle;
            return Optional.of(new PublicChatInfo(chat.id(), chat.username(), title, sourceType));
        } catch (Exception ex) {
            log.debug(
                    "Bot API getChat lookup failed for {}: {}",
                    queryHandle,
                    LogSanitizer.describe(ex));
            return Optional.empty();
        }
    }

    private static String mapSourceType(String telegramType) {
        if (telegramType == null) {
            return "CHANNEL";
        }
        return switch (telegramType.toLowerCase(Locale.ROOT)) {
            case "group" -> "GROUP";
            case "supergroup" -> "SUPERGROUP";
            default -> "CHANNEL";
        };
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GetChatResponse(boolean ok, ChatResult result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResult(long id, String type, String title, String username) {}
}
