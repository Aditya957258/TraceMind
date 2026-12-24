package com.tracemind.backend.security;

import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountAuthenticationService {

    private final UserAccountRepository repository;
    private final PasswordEncoder encoder;
    private final String dummyHash;

    public AccountAuthenticationService(
            UserAccountRepository repository,
            PasswordEncoder encoder) {

        this.repository = repository;
        this.encoder = encoder;
        this.dummyHash = encoder.encode(
                java.util.UUID.randomUUID().toString());
    }

    @Transactional(readOnly = true)
    public UserIdentity authenticate(
            String inputEmail,
            String password) {

        return authenticateSession(inputEmail, password).user();
    }

    record AuthenticatedSession(
            UserIdentity user,
            long credentialVersion) {}

    @Transactional(readOnly = true)
    public AuthenticatedSession authenticateSession(
            String inputEmail,
            String password) {

        if (password == null
                || password.length() > 72
                || password.getBytes(
                        StandardCharsets.UTF_8).length > 72
                || password.codePoints().anyMatch(cp ->
                        Character.isISOControl(cp)
                        || Character.getType(cp)
                            == Character.SURROGATE)) {

            throw unauthorized();
        }

        String email;

        try {
            email = AccountEmail.normalize(inputEmail);
        } catch (IllegalArgumentException failure) {
            throw unauthorized();
        }

        UserAccount account =
                repository.findByEmail(email).orElse(null);

        String hash = account == null
                ? dummyHash
                : account.passwordHash();

        boolean matches = encoder.matches(password, hash);

        if (!matches
                || account == null
                || !account.isEnabled()) {

            throw unauthorized();
        }

        return new AuthenticatedSession(
                UserIdentity.from(account),
                account.credentialVersion());
    }

    @Transactional(readOnly = true)
    public UserIdentity currentUser(String principal) {

        if (principal == null || principal.isBlank()) {
            throw unauthorized();
        }

        java.util.UUID id;

        try {
            id = java.util.UUID.fromString(principal);
        } catch (IllegalArgumentException failure) {
            throw unauthorized();
        }

        return repository.findById(id)
                .filter(account -> account.isEnabled())
                .map(UserIdentity::from)
                .orElseThrow(
                        AccountAuthenticationService::unauthorized);
    }


    @Transactional(readOnly = true)
    public java.util.UUID findActiveAccountId(String inputEmail) {

        String email;

        try {
            email = AccountEmail.normalize(inputEmail);
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid invitation email");
        }

        return repository.findByEmail(email)
                .filter(account -> account.isEnabled())
                .map(account -> account.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Invitation recipient unavailable"));
    }

    @Transactional(readOnly = true)
    public void validateSession(
            String principal,
            long credentialVersion) {

        java.util.UUID id;

        try {
            id = java.util.UUID.fromString(principal);
        } catch (IllegalArgumentException failure) {
            throw unauthorized();
        }

        repository.findById(id)
                .filter(UserAccount::isEnabled)
                .filter(account ->
                        account.credentialVersion()
                                == credentialVersion)
                .orElseThrow(
                        AccountAuthenticationService::unauthorized);
    }

    private static ResponseStatusException unauthorized() {

        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid credentials or session");
    }
}
