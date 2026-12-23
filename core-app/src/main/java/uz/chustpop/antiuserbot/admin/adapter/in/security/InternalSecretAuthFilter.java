package uz.chustpop.antiuserbot.admin.adapter.in.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

public class InternalSecretAuthFilter extends OncePerRequestFilter {

    private static final String HEADER = "X-Internal-Secret";
    private static final UrlPathHelper URL_PATH_HELPER = new UrlPathHelper();

    private final byte[] expectedSecretBytes;

    public InternalSecretAuthFilter(String expectedSecret) {
        this.expectedSecretBytes = expectedSecret.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Matches on the decoded, normalized servlet path (what Spring MVC and Spring Security route
     * on), never on the raw request URI: a raw-URI check is bypassed by percent-encoding ({@code
     * /%69nternal/...}) while the request is still routed to {@code /internal/**}.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !isInternalPath(request);
    }

    static boolean isInternalPath(HttpServletRequest request) {
        String servletPath = request.getServletPath() != null ? request.getServletPath() : "";
        String pathInfo = request.getPathInfo() != null ? request.getPathInfo() : "";
        // Deny-biased: the secret is required when either view of the path is internal.
        return isInternal(servletPath + pathInfo)
                || isInternal(URL_PATH_HELPER.getPathWithinApplication(request));
    }

    private static boolean isInternal(String path) {
        return path.equals("/internal") || path.startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String provided = request.getHeader(HEADER);
        if (provided == null
                || !MessageDigest.isEqual(
                        expectedSecretBytes, provided.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            return;
        }
        filterChain.doFilter(request, response);
    }
}
