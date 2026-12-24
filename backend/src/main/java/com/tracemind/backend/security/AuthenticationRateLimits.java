package com.tracemind.backend.security;

import java.time.Duration;
import java.util.function.LongSupplier;

@org.springframework.stereotype.Component
final class AuthenticationRateLimits {

    private final BoundedRateLimiter globalLogin;
    private final BoundedRateLimiter globalRegistration;
    private final BoundedRateLimiter emailLogin;
    private final BoundedRateLimiter passwordChange;
    private final BoundedRateLimiter globalPasswordChange;

    @org.springframework.beans.factory.annotation.Autowired
    AuthenticationRateLimits() {
        this(System::nanoTime);
    }

    AuthenticationRateLimits(LongSupplier ticker) {

        globalLogin = new BoundedRateLimiter(
                120, Duration.ofMinutes(1), 1, ticker);

        globalRegistration = new BoundedRateLimiter(
                30, Duration.ofMinutes(1), 1, ticker);

        emailLogin = new BoundedRateLimiter(
                10, Duration.ofMinutes(5), 4096, ticker);

        passwordChange = new BoundedRateLimiter(
                5, Duration.ofMinutes(15), 4096, ticker);

        globalPasswordChange = new BoundedRateLimiter(
                60, Duration.ofMinutes(1), 1, ticker);
    }

    BoundedRateLimiter.Decision changePassword(String accountId) {

        var global = globalPasswordChange.acquire(
                "password-change");

        if (!global.allowed()) {
            return global;
        }

        return passwordChange.acquire(accountId);
    }

    BoundedRateLimiter.Decision registration() {

        return globalRegistration.acquire("registration");
    }

    BoundedRateLimiter.Decision login(String inputEmail) {

        var global = globalLogin.acquire("login");

        if (!global.allowed()) {
            return global;
        }

        String email;

        try {
            email = AccountEmail.normalize(inputEmail);
        } catch (IllegalArgumentException invalid) {
            return global;
        }

        return emailLogin.acquire(email);
    }
}
