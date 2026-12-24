package com.tracemind.backend.security;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountPasswordService {

    private final UserAccountRepository repository;
    private final PasswordEncoder encoder;

    public AccountPasswordService(
            UserAccountRepository repository,
            PasswordEncoder encoder) {

        this.repository = repository;
        this.encoder = encoder;
    }

    @Transactional
    public void changePassword(
            UUID accountId,
            long expectedCredentialVersion,
            PasswordChangeRequest request) {

        if (accountId == null || request == null) {
            throw unauthorized();
        }

        String current = request.currentPassword();

        if (current == null
                || current.length() > 72
                || current.getBytes(StandardCharsets.UTF_8).length > 72
                || current.codePoints().anyMatch(cp ->
                        Character.isISOControl(cp)
                        || Character.getType(cp)
                            == Character.SURROGATE)) {

            throw unauthorized();
        }

        String next = AccountRegistrationService
                .validatePassword(request.newPassword());

        UserAccount account = repository
                .findForCredentialUpdate(accountId)
                .filter(UserAccount::isEnabled)
                .orElseThrow(AccountPasswordService::unauthorized);

        if (account.credentialVersion() != expectedCredentialVersion
                || !encoder.matches(current, account.passwordHash())) {

            throw unauthorized();
        }

        if (current.equals(next)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "New password must differ from current password");
        }

        account.replacePasswordHash(encoder.encode(next));

        repository.saveAndFlush(account);
    }

    private static ResponseStatusException unauthorized() {

        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid credentials or session");
    }
}
