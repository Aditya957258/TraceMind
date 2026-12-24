package com.tracemind.backend.security;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

final class BoundedRateLimiter {

    private final int limit;
    private final long windowNanos;
    private final int maxKeys;
    private final LongSupplier ticker;

    private final Map<String, Window> windows =
            new HashMap<>();

    BoundedRateLimiter(
            int limit,
            Duration window,
            int maxKeys) {

        this(limit, window, maxKeys, System::nanoTime);
    }

    BoundedRateLimiter(
            int limit,
            Duration window,
            int maxKeys,
            LongSupplier ticker) {

        if (limit < 1 || maxKeys < 1
                || window.isZero()
                || window.isNegative()) {

            throw new IllegalArgumentException(
                    "Invalid rate limit configuration");
        }

        this.limit = limit;
        this.windowNanos = window.toNanos();
        this.maxKeys = maxKeys;
        this.ticker = Objects.requireNonNull(ticker);
    }

    synchronized Decision acquire(String key) {

        Objects.requireNonNull(key);

        if (key.isBlank() || key.length() > 256) {
            throw new IllegalArgumentException(
                    "Invalid rate limit key");
        }

        long now = ticker.getAsLong();
        Window current = windows.get(key);

        if (current != null
                && now - current.startedAt >= windowNanos) {

            windows.remove(key);
            current = null;
        }

        if (current == null) {

            if (windows.size() >= maxKeys) {

                windows.entrySet().removeIf(entry ->
                        now - entry.getValue().startedAt
                                >= windowNanos);
            }

            if (windows.size() >= maxKeys) {

                return new Decision(
                        false, seconds(windowNanos));
            }

            current = new Window(now);
            windows.put(key, current);
        }

        if (current.used >= limit) {

            return new Decision(
                    false,
                    seconds(windowNanos
                            - (now - current.startedAt)));
        }

        current.used++;

        return new Decision(true, 0);
    }

    private static long seconds(long nanos) {

        return Math.max(1,
                1 + (nanos - 1) / 1_000_000_000L);
    }

    record Decision(
            boolean allowed,
            long retryAfterSeconds) {
    }

    private static final class Window {

        private final long startedAt;
        private int used;

        private Window(long startedAt) {
            this.startedAt = startedAt;
        }
    }
}
