package com.tracemind.backend.security;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:password_change_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class AccountPasswordServiceIntegrationTest {

    private static final String OLD = "Original-Password-2026!";
    private static final String NEXT = "Updated-Password-2026!";

    @Autowired
    private AccountRegistrationService registration;

    @Autowired
    private AccountAuthenticationService authentication;

    @Autowired
    private AccountPasswordService passwords;

    @Autowired
    private UserAccountRepository repository;

    @Autowired
    private PasswordEncoder encoder;

    private UserIdentity register() {
        return registration.register(new RegistrationRequest(
                UUID.randomUUID() + "@example.test",
                "Password Test",
                OLD));
    }

    private UserAccount account(UserIdentity user) {
        return repository.findById(user.id()).orElseThrow();
    }

    private void assertStatus(
            int expected,
            org.junit.jupiter.api.function.Executable action) {

        var failure = assertThrows(
                ResponseStatusException.class, action);

        assertEquals(expected, failure.getStatusCode().value());
    }

    @Test
    void changesPasswordAndIncrementsCredentialVersion() {

        var user = register();
        assertEquals(0L, account(user).credentialVersion());

        passwords.changePassword(user.id(), 0L,
                new PasswordChangeRequest(OLD, NEXT));

        var updated = account(user);

        assertEquals(1L, updated.credentialVersion());
        assertTrue(encoder.matches(NEXT, updated.passwordHash()));
        assertFalse(encoder.matches(OLD, updated.passwordHash()));

        assertStatus(401, () ->
                authentication.authenticate(user.email(), OLD));

        assertEquals(user.id(),
                authentication.authenticate(user.email(), NEXT).id());
    }

    @Test
    void rejectsIncorrectCurrentPassword() {

        var user = register();

        assertStatus(401, () ->
                passwords.changePassword(user.id(), 0L,
                        new PasswordChangeRequest("Wrong123", NEXT)));

        assertEquals(0L, account(user).credentialVersion());
        assertTrue(encoder.matches(OLD, account(user).passwordHash()));
    }

    @Test
    void rejectsWeakNewPassword() {

        var user = register();

        assertStatus(400, () ->
                passwords.changePassword(user.id(), 0L,
                        new PasswordChangeRequest(OLD, "weak")));

        assertEquals(0L, account(user).credentialVersion());
    }

    @Test
    void rejectsUnchangedPassword() {

        var user = register();

        assertStatus(400, () ->
                passwords.changePassword(user.id(), 0L,
                        new PasswordChangeRequest(OLD, OLD)));

        assertEquals(0L, account(user).credentialVersion());
    }

    @Test
    void rejectsStaleCredentialVersion() {

        var user = register();

        passwords.changePassword(user.id(), 0L,
                new PasswordChangeRequest(OLD, NEXT));

        assertStatus(401, () ->
                passwords.changePassword(user.id(), 0L,
                        new PasswordChangeRequest(
                                NEXT, "Another-Password-2026!")));

        assertEquals(1L, account(user).credentialVersion());
    }

    @Test
    void rejectsUnknownAccount() {

        assertStatus(401, () ->
                passwords.changePassword(UUID.randomUUID(), 0L,
                        new PasswordChangeRequest(OLD, NEXT)));
    }

    @Test
    void redactsPasswordChangeRequest() {

        var request = new PasswordChangeRequest(OLD, NEXT);

        assertEquals(
                "PasswordChangeRequest[redacted]",
                request.toString());
    }

    @Test
    void permitsOnlyOneConcurrentPasswordChange() throws Exception {

        var user = register();
        var start = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {

            var first = executor.submit(() -> {
                start.await();
                return attemptChange(user, NEXT);
            });

            var second = executor.submit(() -> {
                start.await();
                return attemptChange(
                        user, "Alternative-Password-2026!");
            });

            start.countDown();

            int a = first.get(20, TimeUnit.SECONDS);
            int b = second.get(20, TimeUnit.SECONDS);

            assertTrue(
                    (a == 204 && b == 401)
                    || (a == 401 && b == 204));

            assertEquals(1L, account(user).credentialVersion());
        }
    }

    private int attemptChange(UserIdentity user, String next) {

        try {
            passwords.changePassword(user.id(), 0L,
                    new PasswordChangeRequest(OLD, next));
            return 204;

        } catch (ResponseStatusException failure) {
            return failure.getStatusCode().value();
        }
    }
}
