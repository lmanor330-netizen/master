package com.fleetpro.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class LoginAttemptServiceTest {

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void locksAccountAfterRepeatedFailuresAndUnlocksLater() {
        MutableClock clock = new MutableClock();
        LoginAttemptService service = new LoginAttemptService(clock);
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES_PER_ACCOUNT - 1; i++) {
            service.recordFailure("10.0.0.1", "Admin");
        }
        assertThat(service.secondsLocked("10.0.0.1", "admin")).isZero();

        service.recordFailure("10.0.0.1", "admin ");
        assertThat(service.secondsLocked("10.0.0.1", "ADMIN")).isPositive();
        assertThat(service.secondsLocked("10.0.0.2", "admin")).isZero(); // other address unaffected

        clock.now = clock.now.plus(LoginAttemptService.LOCK_DURATION).plus(Duration.ofSeconds(1));
        assertThat(service.secondsLocked("10.0.0.1", "admin")).isZero();
    }

    @Test
    void locksAddressThatTriesManyUsernames() {
        LoginAttemptService service = new LoginAttemptService(new MutableClock());
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES_PER_ADDRESS; i++) {
            service.recordFailure("10.0.0.9", "user" + i);
        }
        assertThat(service.secondsLocked("10.0.0.9", "someone-new")).isPositive();
    }

    @Test
    void successClearsAccountFailures() {
        LoginAttemptService service = new LoginAttemptService(new MutableClock());
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES_PER_ACCOUNT - 1; i++) {
            service.recordFailure("10.0.0.1", "admin");
        }
        service.recordSuccess("10.0.0.1", "admin");
        service.recordFailure("10.0.0.1", "admin");
        assertThat(service.secondsLocked("10.0.0.1", "admin")).isZero();
    }
}
