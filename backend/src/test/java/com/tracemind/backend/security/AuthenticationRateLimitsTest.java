package com.tracemind.backend.security;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticationRateLimitsTest {

    private final AtomicLong clock = new AtomicLong();

    private final AuthenticationRateLimits limits =
            new AuthenticationRateLimits(clock::get);

    @Test
    void limitsNormalizedEmailAttempts() {

        for (int i = 0; i < 10; i++) {
            assertTrue(limits.login(
                    "User@Example.com").allowed());
        }

        var denied = limits.login(" user@example.com ");

        assertFalse(denied.allowed());
        assertEquals(300, denied.retryAfterSeconds());
    }

    @Test
    void isolatesDifferentEmails() {

        for (int i = 0; i < 10; i++) {
            assertTrue(limits.login(
                    "a@example.com").allowed());
        }

        assertFalse(limits.login("a@example.com").allowed());
        assertTrue(limits.login("b@example.com").allowed());
    }

    @Test
    void limitsRegistrationRequests() {

        for (int i = 0; i < 30; i++) {
            assertTrue(limits.registration().allowed());
        }

        var denied = limits.registration();

        assertFalse(denied.allowed());
        assertEquals(60, denied.retryAfterSeconds());
    }

    @Test
    void limitsLoginAcrossDifferentEmails() {

        for (int i = 0; i < 120; i++) {
            assertTrue(limits.login(
                    "user" + i + "@example.com").allowed());
        }

        assertFalse(limits.login(
                "another@example.com").allowed());
    }

    @Test
    void invalidEmailsStillConsumeGlobalAllowance() {

        for (int i = 0; i < 120; i++) {
            assertTrue(limits.login(null).allowed());
        }

        assertFalse(limits.login("invalid").allowed());
    }

    @Test
    void restoresLoginAllowanceAfterExpiration() {

        for (int i = 0; i < 10; i++) {
            assertTrue(limits.login(
                    "a@example.com").allowed());
        }

        assertFalse(limits.login("a@example.com").allowed());

        clock.set(Duration.ofMinutes(5).toNanos());

        assertTrue(limits.login("a@example.com").allowed());
    }

    @Test
    void restoresRegistrationAllowanceAfterExpiration() {

        for (int i = 0; i < 30; i++) {
            assertTrue(limits.registration().allowed());
        }

        assertFalse(limits.registration().allowed());

        clock.set(Duration.ofMinutes(1).toNanos());

        assertTrue(limits.registration().allowed());
    }

    @Test
    void separatesLoginAndRegistrationBudgets() {

        for (int i = 0; i < 30; i++) {
            assertTrue(limits.registration().allowed());
        }

        assertFalse(limits.registration().allowed());
        assertTrue(limits.login("a@example.com").allowed());
    }
}
