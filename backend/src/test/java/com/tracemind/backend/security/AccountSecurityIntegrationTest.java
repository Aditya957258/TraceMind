package com.tracemind.backend.security;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:account_security_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
})
class AccountSecurityIntegrationTest {

    private static final String PASSWORD =
            "Integration-test-password-2026!";

    @Autowired
    private AccountRegistrationService registration;

    @Autowired
    private AccountAuthenticationService authentication;

    @Autowired
    private UserAccountRepository repository;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private JdbcTemplate jdbc;

    private String email() {
        return UUID.randomUUID() + "@example.test";
    }

    private UserIdentity register(String email) {
        return registration.register(
                new RegistrationRequest(
                        email, "Integration Test", PASSWORD));
    }

    private void assertStatus(
            int expected,
            org.junit.jupiter.api.function.Executable action) {

        var exception = assertThrows(
                ResponseStatusException.class, action);

        assertEquals(
                expected,
                exception.getStatusCode().value());
    }

    @Test
    void storesBcryptHashInsteadOfPlaintext() {
        var identity = register(email());

        var account = repository.findById(identity.id())
                .orElseThrow();

        String hash = account.passwordHash();

        assertNotEquals(PASSWORD, hash);
        assertTrue(hash.matches(
                "^\\$2[aby]\\$12\\$.{53}$"));
        assertTrue(encoder.matches(PASSWORD, hash));
        assertFalse(encoder.matches("wrong-password", hash));
        assertTrue(account.isEnabled());
    }

    @Test
    void normalizesEmailBeforePersistence() {
        String email = email();

        var identity = register(
                "  " + email.toUpperCase(
                        java.util.Locale.ROOT) + "  ");

        assertEquals(email, identity.email());
        assertTrue(repository.findByEmail(email).isPresent());
    }

    @Test
    void rejectsDuplicateNormalizedEmail() {
        String email = email();

        register(email);

        assertStatus(409, () ->
                register(email.toUpperCase(
                        java.util.Locale.ROOT)));
    }

    @Test
    void acceptsSixCharacterComplexPassword() {
        String email = email();

        var identity = registration.register(
                new RegistrationRequest(
                        email, "Test User", "Abc123"));

        assertEquals(email, identity.email());
        assertTrue(repository.existsByEmail(email));
    }

    @Test
    void rejectsPasswordMissingUppercase() {
        assertInvalidPassword("abc123");
    }

    @Test
    void rejectsPasswordMissingLowercase() {
        assertInvalidPassword("ABC123");
    }

    @Test
    void rejectsPasswordMissingDigit() {
        assertInvalidPassword("Abcdef");
    }

    @Test
    void rejectsComplexPasswordBelowSixCharacters() {
        assertInvalidPassword("Ab123");
    }

    private void assertInvalidPassword(String password) {
        String email = email();

        assertStatus(400, () ->
                registration.register(
                        new RegistrationRequest(
                                email, "Test User", password)));

        assertFalse(repository.existsByEmail(email));
    }

    @Test
    void rejectsWeakPassword() {
        String email = email();

        assertStatus(400, () ->
                registration.register(
                        new RegistrationRequest(
                                email, "Test User", "weak")));

        assertFalse(repository.existsByEmail(email));
    }

    @Test
    void rejectsPasswordBeyondBcryptByteLimit() {
        String email = email();

        assertStatus(400, () ->
                registration.register(
                        new RegistrationRequest(
                                email,
                                "Test User",
                                "Aa1" + "é".repeat(35))));

        assertFalse(repository.existsByEmail(email));
    }

    @Test
    void authenticatesCorrectCredentials() {
        var identity = register(email());

        var result = authentication.authenticate(
                identity.email(), PASSWORD);

        assertEquals(identity.id(), result.id());
        assertEquals(identity.email(), result.email());
    }

    @Test
    void rejectsIncorrectPassword() {
        var identity = register(email());

        assertStatus(401, () ->
                authentication.authenticate(
                        identity.email(), "incorrect-password"));
    }

    @Test
    void rejectsUnknownAccount() {
        assertStatus(401, () ->
                authentication.authenticate(
                        email(), PASSWORD));
    }

    @Test
    void resolvesPersistedAccountIdentity() {
        var identity = register(email());

        var result = authentication.currentUser(
                identity.id().toString());

        assertEquals(identity.id(), result.id());
        assertEquals(identity.email(), result.email());
    }

    @Test
    void rejectsInvalidPrincipal() {
        assertStatus(401, () ->
                authentication.currentUser("invalid-uuid"));
    }

    @Test
    void rejectsDeletedAccountIdentity() {
        var identity = register(email());

        repository.deleteById(identity.id());

        assertStatus(401, () ->
                authentication.currentUser(
                        identity.id().toString()));
    }

    @Test
    void disabledAccountCannotAuthenticate() {
        var identity = register(email());

        assertEquals(1, jdbc.update(
                "UPDATE user_accounts SET enabled = false WHERE id = ?",
                identity.id()));

        assertFalse(repository.findById(identity.id())
                .orElseThrow().isEnabled());

        assertStatus(401, () ->
                authentication.authenticate(
                        identity.email(), PASSWORD));
    }

    @Test
    void disabledAccountCannotRestoreIdentity() {
        var identity = register(email());

        assertEquals(1, jdbc.update(
                "UPDATE user_accounts SET enabled = false WHERE id = ?",
                identity.id()));

        assertStatus(401, () ->
                authentication.currentUser(
                        identity.id().toString()));
    }
}
