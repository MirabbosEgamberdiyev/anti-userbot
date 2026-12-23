package uz.chustpop.antiuserbot.worker.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;

@Component
public class WorkerInternalSecretFilter extends OncePerRequestFilter {

    private static final String HEADER = "X-Internal-Secret";
    private static final UrlPathHelper URL_PATH_HELPER = new UrlPathHelper();

    private final byte[] expectedSecretBytes;

    public WorkerInternalSecretFilter(MonitorWorkerProperties properties) {
        this.expectedSecretBytes = properties.internalApiSecret().getBytes(StandardCharsets.UTF_8);
    }

    /** Endpoints reachable without the secret; everything else requires it (default deny). */
    private static final Set<String> PUBLIC_PATHS =
            Set.of(
                    "/actuator/health",
                    "/actuator/health/liveness",
                    "/actuator/health/readiness",
                    "/actuator/prometheus");

    /**
     * Default deny on the decoded, normalized servlet path. A raw-URI prefix check would be
     * bypassed by {@code /%69nternal/...} or {@code /internal;x/...}, which Spring MVC still routes
     * to the internal controllers.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String servletPath = request.getServletPath() != null ? request.getServletPath() : "";
        String pathInfo = request.getPathInfo() != null ? request.getPathInfo() : "";
        String path = servletPath + pathInfo;
        if (path.isEmpty()) {
            path = URL_PATH_HELPER.getPathWithinApplication(request);
        }
        return PUBLIC_PATHS.contains(path);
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
