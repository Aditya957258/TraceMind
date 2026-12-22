package com.tracemind.backend.security;

public record RegistrationRequest(
        String email,
        String displayName,
        String password) {

    @Override
    public String toString() {
        return "RegistrationRequest[redacted]";
    }
}
