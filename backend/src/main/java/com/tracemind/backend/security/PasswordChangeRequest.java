package com.tracemind.backend.security;

public record PasswordChangeRequest(
        String currentPassword,
        String newPassword) {

    @Override
    public String toString() {
        return "PasswordChangeRequest[redacted]";
    }
}
