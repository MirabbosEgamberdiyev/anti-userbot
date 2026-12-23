package uz.chustpop.antiuserbot.admin.adapter.in.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalSecretAuthFilterTest {

    private final InternalSecretAuthFilter filter = new InternalSecretAuthFilter("s3cret");

    private boolean passes(String requestUri, String servletPath, String secret) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", requestUri);
        request.setServletPath(servletPath);
        if (secret != null) {
            request.addHeader("X-Internal-Secret", secret);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reached = new AtomicBoolean();
        FilterChain chain = (req, res) -> reached.set(true);
        filter.doFilter(request, response, chain);
        return reached.get() && response.getStatus() == 200;
    }

    @Test
    void requiresSecretOnInternalPaths() throws Exception {
        assertThat(passes("/internal/v1/x", "/internal/v1/x", null)).isFalse();
        assertThat(passes("/internal/v1/x", "/internal/v1/x", "wrong")).isFalse();
        assertThat(passes("/internal/v1/x", "/internal/v1/x", "s3cret")).isTrue();
    }

    @Test
    void percentEncodedPathIsJudgedByItsDecodedServletPath() throws Exception {
        // The container decodes /%69nternal to /internal and routes it to the internal API.
        assertThat(
                        passes(
                                "/%69nternal/v1/external-sources/active",
                                "/internal/v1/external-sources/active", null))
                .isFalse();
        assertThat(passes("/internal;jsessionid=1/v1/x", "/internal/v1/x", null)).isFalse();
    }

    @Test
    void publicPathsAreNotAffected() throws Exception {
        assertThat(passes("/api/v1/stats", "/api/v1/stats", null)).isTrue();
        assertThat(passes("/internalize", "/internalize", null)).isTrue();
    }
}
