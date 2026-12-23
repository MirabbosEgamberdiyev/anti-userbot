package uz.chustpop.antiuserbot.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.tdlight.jni.TdApi;
import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;
import uz.chustpop.antiuserbot.worker.config.RedactingLogJsonMembersCustomizer;
import uz.chustpop.antiuserbot.worker.tdlib.PassiveTdlibGuard;
import uz.chustpop.antiuserbot.worker.web.WorkerInternalSecretFilter;

class WorkerHardeningTest {

    private final WorkerInternalSecretFilter filter =
            new WorkerInternalSecretFilter(
                    new MonitorWorkerProperties(
                            "w",
                            "http://core",
                            "top-secret",
                            new MonitorWorkerProperties.TdlibProperties(
                                    false, 0, "", "", "./x", 60000L, 30000L)));

    private boolean passes(String uri, String servletPath, String secret) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setServletPath(servletPath);
        if (secret != null) {
            request.addHeader("X-Internal-Secret", secret);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reached = new AtomicBoolean();
        FilterChain chain = (req, res) -> reached.set(true);
        filter.doFilter(request, response, chain);
        return reached.get();
    }

    @Test
    void otpEndpointCannotBeReachedWithEncodedPathOrWithoutSecret() throws Exception {
        assertThat(passes("/internal/v1/tdlib/auth/code", "/internal/v1/tdlib/auth/code", null))
                .isFalse();
        assertThat(passes("/%69nternal/v1/tdlib/auth/code", "/internal/v1/tdlib/auth/code", null))
                .isFalse();
        assertThat(passes("/internal;a=b/v1/tdlib/status", "/internal/v1/tdlib/status", null))
                .isFalse();
        // Default deny: anything not explicitly public needs the secret.
        assertThat(passes("/actuator/env", "/actuator/env", null)).isFalse();
        assertThat(
                        passes(
                                "/internal/v1/tdlib/auth/code",
                                "/internal/v1/tdlib/auth/code",
                                "top-secret"))
                .isTrue();
    }

    @Test
    void healthAndMetricsStayReachableForProbesAndPrometheus() throws Exception {
        assertThat(passes("/actuator/health/readiness", "/actuator/health/readiness", null))
                .isTrue();
        assertThat(passes("/actuator/prometheus", "/actuator/prometheus", null)).isTrue();
    }

    @Test
    void onlyReadOnlyTdlibRequestsAreAllowed() {
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.OpenChat(1L))).isTrue();
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.SearchPublicChat("x"))).isTrue();
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.GetMessage(1L, 2L))).isTrue();

        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.SendMessage())).isFalse();
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.ForwardMessages())).isFalse();
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.JoinChat(1L))).isFalse();
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.ViewMessages())).isFalse();
        assertThat(PassiveTdlibGuard.isAllowed(new TdApi.AddMessageReaction())).isFalse();
        assertThat(PassiveTdlibGuard.isAllowed(null)).isFalse();
        assertThatThrownBy(() -> PassiveTdlibGuard.requirePassive(new TdApi.SendMessage()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SendMessage");
    }

    @Test
    void floodWaitSecondsAreParsedFromTdlibErrors() {
        assertThat(PassiveTdlibGuard.floodWaitSeconds(new TdApi.Error(420, "FLOOD_WAIT_37")))
                .isEqualTo(37L);
        assertThat(
                        PassiveTdlibGuard.floodWaitSeconds(
                                new TdApi.Error(429, "Too Many Requests: retry after 12")))
                .isEqualTo(12L);
        assertThat(PassiveTdlibGuard.floodWaitSeconds(new TdApi.Error(420, "FLOOD_WAIT")))
                .isEqualTo(60L);
        assertThat(PassiveTdlibGuard.floodWaitSeconds(new TdApi.Error(400, "CHAT_INVALID")))
                .isZero();
        assertThat(PassiveTdlibGuard.floodWaitSeconds(new TdApi.Error(420, "FLOOD_WAIT_999999")))
                .isEqualTo(86_400L);
    }

    @Test
    void workerLogRedactorHidesTokensPhonesAndApiHashButKeepsChatIds() {
        String line =
                "send code to +998 90 123 45 67 api_hash=0123456789abcdef phone_number:"
                        + " 998901234567 bot 1234567890:AAHabcdefghijklmnopqrstuvwxyz0123456"
                        + " sourceChatId=-1001234567890";
        String redacted = RedactingLogJsonMembersCustomizer.redact(line);
        assertThat(redacted)
                .doesNotContain("123 45 67")
                .doesNotContain("0123456789abcdef")
                .doesNotContain("998901234567")
                .doesNotContain("AAHabcdefghij")
                .contains("-1001234567890");
    }
}
