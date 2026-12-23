package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.shared.domain.SlidingWindowRateLimiter;

/**
 * Brute-force protection for {@code POST /api/v1/auth/token}: at most {@link #PER_CLIENT_FAILURES}
 * failed code exchanges per client address and {@link #GLOBAL_FAILURES} in total per {@link
 * #WINDOW}. A blocked caller gets 429 without the code even being checked.
 */
@Component
public class LoginAttemptGuard {

    static final int PER_CLIENT_FAILURES = 10;
    // High enough that an attacker cannot cheaply lock every admin out, low enough that a
    // distributed brute force of a 10-char, 5-minute code stays hopeless (~96k guesses per day).
    static final int GLOBAL_FAILURES = 1000;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final String GLOBAL_KEY = "*";

    private final SlidingWindowRateLimiter perClient;
    private final SlidingWindowRateLimiter global;

    public LoginAttemptGuard(Clock clock) {
        this.perClient = new SlidingWindowRateLimiter(PER_CLIENT_FAILURES, WINDOW, clock);
        this.global = new SlidingWindowRateLimiter(GLOBAL_FAILURES, WINDOW, clock);
    }

    /** Time the client must wait, or empty when it may try now. */
    public Optional<Duration> blockedFor(String clientKey) {
        Optional<Duration> client = perClient.blockedFor(clientKey);
        return client.isPresent() ? client : global.blockedFor(GLOBAL_KEY);
    }

    public void recordFailure(String clientKey) {
        perClient.record(clientKey);
        global.record(GLOBAL_KEY);
    }

    public void recordSuccess(String clientKey) {
        perClient.reset(clientKey);
    }
}
