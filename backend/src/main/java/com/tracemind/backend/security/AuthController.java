package com.tracemind.backend.security;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.security.authentication
        .UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority
        .SimpleGrantedAuthority;
import org.springframework.security.core.context
        .SecurityContextHolder;
import org.springframework.security.web.context
        .HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf
        .HttpSessionCsrfTokenRepository;
import org.springframework.security.web.authentication.logout
        .SecurityContextLogoutHandler;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AccountRegistrationService registration;
    private final AccountAuthenticationService authentication;

    private final AuthenticationRateLimits rateLimits;
    private final AccountPasswordService passwords;

    private final Semaphore credentialPermit =
            new Semaphore(2);

    private final HttpSessionSecurityContextRepository contexts =
            new HttpSessionSecurityContextRepository();

    private final HttpSessionCsrfTokenRepository csrfTokens =
            new HttpSessionCsrfTokenRepository();

    public AuthController(
            AccountRegistrationService registration,
            AccountAuthenticationService authentication,
            AuthenticationRateLimits rateLimits,
            AccountPasswordService passwords) {

        this.registration = registration;
        this.authentication = authentication;
        this.rateLimits = rateLimits;
        this.passwords = passwords;
    }

    @GetMapping("/csrf")
    public ResponseEntity<Map<String, String>> csrf(
            CsrfToken token) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "headerName", token.getHeaderName(),
                        "token", token.getToken()));
    }

    @PostMapping("/register")
    public ResponseEntity<UserIdentity> register(
            @RequestBody RegistrationRequest input) {

        var decision = rateLimits.registration();

        if (!decision.allowed()) {
            return rateLimited(decision);
        }

        acquirePermit();

        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .cacheControl(CacheControl.noStore())
                    .body(registration.register(input));

        } finally {
            credentialPermit.release();
        }
    }

    @PostMapping("/login")
    public ResponseEntity<UserIdentity> login(
            @RequestBody LoginRequest input,
            HttpServletRequest request,
            HttpServletResponse response) {

        var decision = rateLimits.login(input.email());

        if (!decision.allowed()) {
            return rateLimited(decision);
        }

        acquirePermit();

        try {
            var authenticated = authentication.authenticateSession(
                    input.email(), input.password());

            UserIdentity user = authenticated.user();

            var previous = request.getSession(false);

            if (previous != null) {
                previous.invalidate();
            }

            var session = request.getSession(true);

            session.setMaxInactiveInterval(30 * 60);

            session.setAttribute(
                    "TRACEMIND_CREDENTIAL_VERSION",
                    authenticated.credentialVersion());

            var principal =
                    UsernamePasswordAuthenticationToken.authenticated(
                            user.id().toString(),
                            null,
                            List.of(new SimpleGrantedAuthority(
                                    "ROLE_USER")));

            var context =
                    SecurityContextHolder.createEmptyContext();

            context.setAuthentication(principal);

            SecurityContextHolder.setContext(context);

            contexts.saveContext(
                    context, request, response);

            csrfTokens.saveToken(null, request, response);

            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(user);

        } finally {
            credentialPermit.release();
        }
    }

    @GetMapping("/me")
    public ResponseEntity<UserIdentity> me(
            Authentication principal) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(authentication.currentUser(
                        principal.getName()));
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(
            @RequestBody PasswordChangeRequest input,
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication principal) {

        var session = request.getSession(false);

        Object version = session == null
                ? null
                : session.getAttribute(
                        "TRACEMIND_CREDENTIAL_VERSION");

        if (principal == null
                || !(version instanceof Long credentialVersion)) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid credentials or session");
        }

        var decision = rateLimits.changePassword(
                principal.getName());

        if (!decision.allowed()) {
            return rateLimited(decision);
        }

        acquirePermit();

        try {
            passwords.changePassword(
                    java.util.UUID.fromString(principal.getName()),
                    credentialVersion,
                    input);

            new SecurityContextLogoutHandler().logout(
                    request, response, principal);

            return ResponseEntity.noContent()
                    .cacheControl(CacheControl.noStore())
                    .build();

        } finally {
            credentialPermit.release();
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication principal) {

        new SecurityContextLogoutHandler().logout(
                request, response, principal);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private static <T> ResponseEntity<T> rateLimited(
            BoundedRateLimiter.Decision decision) {

        return ResponseEntity
                .status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After",
                        Long.toString(decision.retryAfterSeconds()))
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private void acquirePermit() {

        if (!credentialPermit.tryAcquire()) {

            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Authentication service busy. Retry shortly.");
        }
    }
}
