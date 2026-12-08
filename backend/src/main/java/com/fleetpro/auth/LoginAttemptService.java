package com.fleetpro.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

/**
 * Limits password guessing: after {@value #MAX_FAILURES_PER_ACCOUNT} failures for the same
 * username from one address, or {@value #MAX_FAILURES_PER_ADDRESS} failures from one address,
 * further login attempts are refused for {@link #LOCK_DURATION}. Kept in memory: the app runs
 * as a single instance and a restart only resets the counters.
 */
@Service
public class LoginAttemptService {

    static final int MAX_FAILURES_PER_ACCOUNT = 5;
    static final int MAX_FAILURES_PER_ADDRESS = 20;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginAttemptService() {
        this(Clock.systemUTC());
    }

    LoginAttemptService(Clock clock) {
        this.clock = clock;
    }

    /** Seconds until the caller may try again, or 0 if not locked. */
    public long secondsLocked(String address, String username) {
        Instant now = clock.instant();
        return Math.max(remaining(accountKey(address, username), MAX_FAILURES_PER_ACCOUNT, now),
                remaining(addressKey(address), MAX_FAILURES_PER_ADDRESS, now));
    }

    public void recordFailure(String address, String username) {
        Instant now = clock.instant();
        if (attempts.size() > MAX_TRACKED_KEYS) {
            attempts.values().removeIf(a -> a.expired(now));
        }
        attempts.compute(accountKey(address, username), (k, a) -> Attempts.increment(a, now));
        attempts.compute(addressKey(address), (k, a) -> Attempts.increment(a, now));
    }

    public void recordSuccess(String address, String username) {
        attempts.remove(accountKey(address, username));
    }

    private long remaining(String key, int max, Instant now) {
        Attempts a = attempts.get(key);
        if (a == null || a.expired(now) || a.count < max) {
            return 0;
        }
        return Math.max(1, Duration.between(now, a.windowStart.plus(LOCK_DURATION)).toSeconds());
    }

    private static String accountKey(String address, String username) {
        return "u|" + address + "|" + (username == null ? "" : username.trim().toLowerCase(Locale.ROOT));
    }

    private static String addressKey(String address) {
        return "a|" + address;
    }

    /** Failures counted from the first failure in the window; the lock ends when the window ends. */
    private record Attempts(int count, Instant windowStart) {

        static Attempts increment(Attempts current, Instant now) {
            if (current == null || current.expired(now)) {
                return new Attempts(1, now);
            }
            return new Attempts(current.count + 1, current.windowStart);
        }

        boolean expired(Instant now) {
            return !now.isBefore(windowStart.plus(LOCK_DURATION));
        }
    }
}
