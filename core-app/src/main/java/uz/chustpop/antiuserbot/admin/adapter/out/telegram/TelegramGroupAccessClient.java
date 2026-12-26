package uz.chustpop.antiuserbot.admin.adapter.out.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.TelegramBotApiClientFactory;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

@Component
public class TelegramGroupAccessClient implements GroupAccessPort {

    private static final Logger log = LoggerFactory.getLogger(TelegramGroupAccessClient.class);

    private final RestClient restClient;
    private volatile Long cachedBotId;
    private volatile String cachedBotUsername;

    public TelegramGroupAccessClient(
            RestClient.Builder restClientBuilder, AntiUserbotProperties properties) {
        this.restClient =
                TelegramBotApiClientFactory.create(
                        restClientBuilder,
                        properties.telegram().apiBaseUrl(),
                        properties.telegram().botToken());
    }

    @Override
    public Optional<GroupAccess> find(String chat) {
        try {
            ChatResponse found =
                    restClient
                            .get()
                            .uri(b -> b.path("/getChat").queryParam("chat_id", chat).build())
                            .retrieve()
                            .body(ChatResponse.class);
            if (found == null || found.result() == null) {
                throw new GroupAccessUnavailableException("Telegram sent an incomplete answer");
            }
            long botId = resolveBotId();
            Chat group = found.result();
            MemberResponse member =
                    restClient
                            .get()
                            .uri(
                                    b ->
                                            b.path("/getChatMember")
                                                    .queryParam("chat_id", group.id())
                                                    .queryParam("user_id", botId)
                                                    .build())
                            .retrieve()
                            .body(MemberResponse.class);
            if (member == null || member.result() == null) {
                throw new GroupAccessUnavailableException("Telegram sent an incomplete answer");
            }
            String status = member.result().status();
            boolean admin = "administrator".equals(status) || "creator".equals(status);
            boolean canRestrict =
                    "creator".equals(status)
                            || Boolean.TRUE.equals(member.result().canRestrictMembers());
            return Optional.of(
                    new GroupAccess(
                            group.id(),
                            group.title(),
                            group.type(),
                            group.username(),
                            admin,
                            admin && canRestrict));
        } catch (HttpClientErrorException.BadRequest | HttpClientErrorException.Forbidden ex) {
            return Optional.empty();
        } catch (RestClientException ex) {
            log.warn("Could not check the bot's rights: {}", LogSanitizer.describe(ex));
            throw new GroupAccessUnavailableException("Telegram did not answer");
        }
    }

    private long resolveBotId() {
        Long id = cachedBotId;
        if (id != null && id > 0L) {
            return id;
        }
        BotResponse bot = restClient.get().uri("/getMe").retrieve().body(BotResponse.class);
        if (bot == null || bot.result() == null) {
            throw new GroupAccessUnavailableException("Telegram sent an incomplete answer");
        }
        cachedBotId = bot.result().id();
        if (bot.result().username() != null && !bot.result().username().isBlank()) {
            cachedBotUsername = bot.result().username();
        }
        return cachedBotId;
    }

    @Override
    public void leave(long chatId) {
        restClient
                .post()
                .uri(b -> b.path("/leaveChat").queryParam("chat_id", chatId).build())
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public Optional<String> botUsername() {
        String existing = cachedBotUsername;
        if (existing != null && !existing.isBlank()) {
            return Optional.of(existing);
        }
        try {
            BotResponse bot = restClient.get().uri("/getMe").retrieve().body(BotResponse.class);
            if (bot != null
                    && bot.result() != null
                    && bot.result().username() != null
                    && !bot.result().username().isBlank()) {
                cachedBotUsername = bot.result().username();
                return Optional.of(cachedBotUsername);
            }
        } catch (RestClientException ex) {
            log.debug("Could not fetch bot username: {}", LogSanitizer.describe(ex));
        }
        return Optional.empty();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(Chat result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Chat(long id, String type, String title, String username) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BotResponse(Bot result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Bot(long id, String username) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MemberResponse(Member result) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Member(
            String status, @JsonProperty("can_restrict_members") Boolean canRestrictMembers) {}
}
