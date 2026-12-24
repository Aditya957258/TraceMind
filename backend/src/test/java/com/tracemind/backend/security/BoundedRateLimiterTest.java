package com.tracemind.backend.security;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoundedRateLimiterTest {

    private final AtomicLong clock = new AtomicLong();

    private BoundedRateLimiter limiter(
            int limit, int maxKeys) {

        return new BoundedRateLimiter(
                limit,
                Duration.ofSeconds(60),
                maxKeys,
                clock::get);
    }

    @Test
    void blocksRequestsAfterLimit() {

        var limiter = limiter(2, 10);

        assertTrue(limiter.acquire("a").allowed());
        assertTrue(limiter.acquire("a").allowed());

        var denied = limiter.acquire("a");

        assertFalse(denied.allowed());
        assertEquals(60, denied.retryAfterSeconds());
    }

    @Test
    void isolatesDifferentKeys() {

        var limiter = limiter(1, 10);

        assertTrue(limiter.acquire("a").allowed());
        assertFalse(limiter.acquire("a").allowed());
        assertTrue(limiter.acquire("b").allowed());
    }

    @Test
    void restoresAllowanceAfterWindowExpires() {

        var limiter = limiter(1, 10);

        assertTrue(limiter.acquire("a").allowed());

        clock.set(Duration.ofSeconds(59).toNanos());

        assertFalse(limiter.acquire("a").allowed());
        assertEquals(1,
                limiter.acquire("a").retryAfterSeconds());

        clock.set(Duration.ofSeconds(60).toNanos());

        assertTrue(limiter.acquire("a").allowed());
    }

    @Test
    void rejectsNewKeysWhenCapacityIsReached() {

        var limiter = limiter(1, 2);

        assertTrue(limiter.acquire("a").allowed());
        assertTrue(limiter.acquire("b").allowed());
        assertFalse(limiter.acquire("c").allowed());
        assertFalse(limiter.acquire("a").allowed());
    }

    @Test
    void reclaimsExpiredEntries() {

        var limiter = limiter(1, 2);

        assertTrue(limiter.acquire("a").allowed());
        assertTrue(limiter.acquire("b").allowed());

        clock.set(Duration.ofSeconds(60).toNanos());

        assertTrue(limiter.acquire("c").allowed());
        assertTrue(limiter.acquire("d").allowed());
    }

    @Test
    void rejectsInvalidConfigurationAndKeys() {

        assertThrows(IllegalArgumentException.class,
                () -> limiter(0, 10));

        assertThrows(IllegalArgumentException.class,
                () -> limiter(1, 0));

        var limiter = limiter(1, 10);

        assertThrows(IllegalArgumentException.class,
                () -> limiter.acquire(" "));

        assertThrows(IllegalArgumentException.class,
                () -> limiter.acquire("x".repeat(257)));
    }

    @Test
    void enforcesLimitAcrossConcurrentRequests()
            throws Exception {

        var limiter = limiter(10, 100);

        try (var executor =
                     Executors.newFixedThreadPool(8)) {

            var tasks = IntStream.range(0, 100)
                    .mapToObj(i -> executor.submit(
                            () -> limiter.acquire("shared")
                                    .allowed()))
                    .toList();

            int accepted = 0;

            for (var task : tasks) {
                if (task.get()) {
                    accepted++;
                }
            }

            assertEquals(10, accepted);
        }
    }
}
