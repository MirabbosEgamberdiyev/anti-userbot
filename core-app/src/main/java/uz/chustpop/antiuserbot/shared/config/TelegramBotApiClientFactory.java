package uz.chustpop.antiuserbot.shared.config;

import java.net.URI;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.support.HttpRequestWrapper;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Builds RestClients for the Telegram Bot API without exposing the bot token.
 *
 * <p>The token is part of every Bot API URL ({@code /bot<token>/method}). Spring and the JDK put
 * the request URL into exception messages ({@code ResourceAccessException: I/O error on POST
 * request for "https://api.telegram.org/bot123:ABC/sendMessage"}), which then end up in logs and in
 * {@code outbox_tasks.last_error}. Clients created here use a placeholder in the base URL; an
 * interceptor substitutes the real token only at the moment the request is executed, so every URL
 * visible to exception messages contains {@code /bot<redacted>}.
 */
@Component
public class TelegramBotApiClientFactory {

    static final String TOKEN_PLACEHOLDER = "__BOT_TOKEN__";

    private final AntiUserbotProperties properties;

    public TelegramBotApiClientFactory(AntiUserbotProperties properties) {
        this.properties = properties;
    }

    public RestClient create(RestClient.Builder builder) {
        return create(
                builder, properties.telegram().apiBaseUrl(), properties.telegram().botToken());
    }

    public static RestClient create(RestClient.Builder builder, String apiBaseUrl, String token) {
        String base =
                apiBaseUrl.endsWith("/")
                        ? apiBaseUrl.substring(0, apiBaseUrl.length() - 1)
                        : apiBaseUrl;
        return builder.clone()
                .baseUrl(base + "/bot" + TOKEN_PLACEHOLDER)
                .requestInterceptor(new TokenInjectingInterceptor(token))
                .build();
    }

    static final class TokenInjectingInterceptor implements ClientHttpRequestInterceptor {

        private final String token;

        TokenInjectingInterceptor(String token) {
            this.token = token;
        }

        @Override
        public ClientHttpResponse intercept(
                HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
                throws java.io.IOException {
            URI original = request.getURI();
            URI withToken = URI.create(original.toString().replace(TOKEN_PLACEHOLDER, token));
            HttpRequest wrapped =
                    new HttpRequestWrapper(request) {
                        @Override
                        public URI getURI() {
                            return withToken;
                        }
                    };
            try {
                return execution.execute(wrapped, body);
            } catch (java.io.IOException ex) {
                // JDK HttpClient exceptions occasionally include the URI; never let it escape.
                throw new java.io.IOException(
                        ex.getClass().getSimpleName()
                                + ": "
                                + String.valueOf(ex.getMessage()).replace(token, "<redacted>"));
            }
        }
    }
}
