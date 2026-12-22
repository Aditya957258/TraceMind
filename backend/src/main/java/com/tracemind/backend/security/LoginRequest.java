package com.tracemind.backend.security;

public record LoginRequest(
        String email,
        String password) {

    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
