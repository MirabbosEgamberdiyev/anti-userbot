package uz.chustpop.antiuserbot.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-23T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }
    }

    @Test
    void allowsUpToLimitPerKeyAndRecoversAfterWindow() {
        MutableClock clock = new MutableClock();
        SlidingWindowRateLimiter limiter =
                new SlidingWindowRateLimiter(2, Duration.ofMinutes(10), clock);

        assertThat(limiter.tryAcquire("a")).isTrue();
        assertThat(limiter.tryAcquire("a")).isTrue();
        assertThat(limiter.tryAcquire("a")).isFalse();
        assertThat(limiter.tryAcquire("b")).isTrue();
        assertThat(limiter.blockedFor("a")).contains(Duration.ofMinutes(10));

        clock.advance(Duration.ofMinutes(4));
        assertThat(limiter.blockedFor("a")).contains(Duration.ofMinutes(6));

        clock.advance(Duration.ofMinutes(6));
        assertThat(limiter.blockedFor("a")).isEmpty();
        assertThat(limiter.tryAcquire("a")).isTrue();
    }

    @Test
    void recordCountsWithoutCheckingAndResetClears() {
        MutableClock clock = new MutableClock();
        SlidingWindowRateLimiter limiter =
                new SlidingWindowRateLimiter(3, Duration.ofMinutes(15), clock);
        for (int i = 0; i < 5; i++) {
            limiter.record("ip");
        }
        assertThat(limiter.blockedFor("ip")).isPresent();
        limiter.reset("ip");
        assertThat(limiter.blockedFor("ip")).isEmpty();
    }

    @Test
    void keyMapIsBoundedSoRandomKeysCannotExhaustMemory() {
        SlidingWindowRateLimiter limiter =
                new SlidingWindowRateLimiter(1, Duration.ofHours(1), Clock.systemUTC());
        for (int i = 0; i < 50_000; i++) {
            limiter.tryAcquire("k" + i);
        }
        // The oldest keys were evicted, so the first key may act again.
        assertThat(limiter.tryAcquire("k0")).isTrue();
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(
                        () ->
                                new SlidingWindowRateLimiter(
                                        0, Duration.ofMinutes(1), Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(1, Duration.ZERO, Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
