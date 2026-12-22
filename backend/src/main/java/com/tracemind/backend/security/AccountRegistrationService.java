package com.tracemind.backend.security;

import java.nio.charset.StandardCharsets;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountRegistrationService {

    private final UserAccountRepository repository;
    private final PasswordEncoder passwordEncoder;

    public AccountRegistrationService(
            UserAccountRepository repository,
            PasswordEncoder passwordEncoder) {

        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public UserIdentity register(RegistrationRequest request) {

        if (request == null) {
            throw invalid("Registration details are required");
        }

        String email;

        try {
            email = AccountEmail.normalize(request.email());
        } catch (IllegalArgumentException failure) {
            throw invalid("Invalid email address");
        }

        String name = validateName(request.displayName());
        String password = validatePassword(request.password());

        if (repository.existsByEmail(email)) {
            throw conflict();
        }

        String hash = passwordEncoder.encode(password);

        UserAccount account = new UserAccount(
                email, name, hash);

        try {
            return UserIdentity.from(
                    repository.saveAndFlush(account));

        } catch (DataIntegrityViolationException failure) {

            throw conflict();
        }
    }

    private static String validateName(String input) {

        if (input == null || input.length() > 200) {
            throw invalid("Invalid display name");
        }

        String name = input.strip();

        if (name.isBlank()
                || name.length() > 100
                || name.codePoints().anyMatch(cp ->
                        Character.isISOControl(cp)
                        || Character.getType(cp)
                            == Character.FORMAT
                        || Character.getType(cp)
                            == Character.SURROGATE)) {

            throw invalid("Invalid display name");
        }

        return name;
    }

    private static String validatePassword(String password) {

        if (password == null || password.length() > 72) {
            throw invalid("Invalid password length");
        }

        int characters = password.codePointCount(
                0, password.length());

        int bytes = password.getBytes(
                StandardCharsets.UTF_8).length;

        if (characters < 6 || bytes > 72) {

            throw invalid(
                    "Password must contain at least 6 "
                    + "characters and at most 72 UTF-8 bytes");
        }

        if (password.isBlank()
                || password.codePoints().anyMatch(cp ->
                        Character.isISOControl(cp)
                        || Character.getType(cp)
                            == Character.SURROGATE)) {

            throw invalid("Invalid password characters");
        }

        boolean uppercase = password.chars()
                .anyMatch(c -> c >= 'A' && c <= 'Z');

        boolean lowercase = password.chars()
                .anyMatch(c -> c >= 'a' && c <= 'z');

        boolean digit = password.chars()
                .anyMatch(c -> c >= '0' && c <= '9');

        if (!uppercase || !lowercase || !digit) {
            throw invalid(
                    "Password must contain at least one uppercase "
                    + "letter, one lowercase letter and one digit");
        }

        return password;
    }

    private static ResponseStatusException invalid(
            String message) {

        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict() {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Account registration could not be completed");
    }
}
