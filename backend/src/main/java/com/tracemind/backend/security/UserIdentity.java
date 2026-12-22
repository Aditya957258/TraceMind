package com.tracemind.backend.security;

import java.time.Instant;
import java.util.UUID;

public record UserIdentity(
        UUID id,
        String email,
        String displayName,
        Instant createdAt) {

    static UserIdentity from(UserAccount account) {

        return new UserIdentity(
                account.getId(),
                account.getEmail(),
                account.getDisplayName(),
                account.getCreatedAt());
    }
}
