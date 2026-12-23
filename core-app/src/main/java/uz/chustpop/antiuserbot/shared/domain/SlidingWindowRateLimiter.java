package uz.chustpop.antiuserbot.shared.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory sliding-window limiter keyed by an arbitrary string (client IP, Telegram user id). The
 * number of tracked keys is bounded, so a flood of distinct keys cannot exhaust memory. Suitable
 * for the single-instance deployment this service targets.
 */
public final class SlidingWindowRateLimiter {

    private static final int MAX_KEYS = 10_000;

    private final int maxEvents;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> events =
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Deque<Instant>> eldest) {
                    return size() > MAX_KEYS;
                }
            };

    public SlidingWindowRateLimiter(int maxEvents, Duration window, Clock clock) {
        if (maxEvents < 1 || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("maxEvents must be >= 1 and window positive");
        }
        this.maxEvents = maxEvents;
        this.window = window;
        this.clock = clock;
    }

    /** Records an event for the key if the limit allows it; returns whether it was allowed. */
    public synchronized boolean tryAcquire(String key) {
        Instant now = clock.instant();
        Deque<Instant> deque = prune(key, now);
        if (deque.size() >= maxEvents) {
            return false;
        }
        deque.addLast(now);
        return true;
    }

    /** Records an event without checking the limit (e.g. a failed login attempt). */
    public synchronized void record(String key) {
        Instant now = clock.instant();
        prune(key, now).addLast(now);
    }

    /** Time until the key is allowed again, or empty when it is allowed now. */
    public synchronized Optional<Duration> blockedFor(String key) {
        Instant now = clock.instant();
        Deque<Instant> deque = prune(key, now);
        if (deque.size() < maxEvents) {
            return Optional.empty();
        }
        Instant oldest = deque.peekFirst();
        Duration remaining = Duration.between(now, oldest.plus(window));
        return Optional.of(remaining.isNegative() ? Duration.ZERO : remaining);
    }

    public synchronized void reset(String key) {
        events.remove(key);
    }

    private Deque<Instant> prune(String key, Instant now) {
        Deque<Instant> deque = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        Instant cutoff = now.minus(window);
        while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
            deque.pollFirst();
        }
        return deque;
    }
}
