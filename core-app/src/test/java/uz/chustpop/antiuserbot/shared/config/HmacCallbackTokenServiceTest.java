package uz.chustpop.antiuserbot.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

class HmacCallbackTokenServiceTest {

    private final HmacCallbackTokenService service =
            new HmacCallbackTokenService(
                    new AntiUserbotProperties(
                            new AntiUserbotProperties.TelegramProperties(
                                    "https://api.telegram.org",
                                    "token",
                                    "secret",
                                    -100L,
                                    -200L,
                                    List.of(),
                                    List.of(),
                                    1000L,
                                    "https://admin.local",
                                    false,
                                    null,
                                    true,
                                    ""),
                            new AntiUserbotProperties.SecurityProperties(
                                    "internal",
                                    "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                    "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                    "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXowMTIzNDU=",
                                    null),
                            new AntiUserbotProperties.DetectionProperties(
                                    0.85, 24, 30, 3, 5, 5, 72, 24, 7, 24, 10, 90, 365, 10L, 30),
                            null,
                            null));

    @Test
    void signsWithin64ByteTelegramLimitAndRejectsTamperedTokens() {
        UUID alertId = UUID.randomUUID();
        String token = service.sign(alertId, CallbackAction.BAN);

        assertThat(token.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(64);
        var verified = service.verify(token);
        assertThat(verified).isPresent();
        assertThat(verified.get().alertId()).isEqualTo(alertId);
        assertThat(verified.get().action()).isEqualTo(CallbackAction.BAN);

        String tampered =
                token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
        assertThat(service.verify(tampered)).isEmpty();
        assertThat(service.verify("forged-data")).isEmpty();
    }
}
