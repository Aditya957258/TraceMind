package com.tracemind.backend.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;
import org.springframework.security.core.context
        .SecurityContextHolder;
import org.springframework.security.web.authentication.logout
        .SecurityContextLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

final class ActiveAccountFilter extends OncePerRequestFilter {

    private final AccountAuthenticationService accounts;

    ActiveAccountFilter(
            AccountAuthenticationService accounts) {

        this.accounts = accounts;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain)
            throws ServletException, IOException {

        var authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof
                        AnonymousAuthenticationToken)) {

            String path = request.getServletPath();

            boolean accountScoped =
                    path.startsWith("/api/v1/")
                    && !path.equals("/api/v1/health")
                    && (!path.startsWith("/api/v1/auth/")
                        || path.equals("/api/v1/auth/logout")
                         || path.equals("/api/v1/auth/change-password"));

            if (accountScoped) {
                String expected = request.getHeader(
                        "X-TraceMind-Account");

                if (!authentication.getName().equals(expected)) {
                    response.setStatus(401);
                    response.setHeader(
                            "Cache-Control", "no-store");
                    response.setContentType("application/json");

                    response.getWriter().write(
                            "{\"status\":401,"
                            + "\"message\":\"Account session changed\"}");

                    return;
                }
            }

            try {
                var session = request.getSession(false);

                Object version = session == null
                        ? null
                        : session.getAttribute(
                                "TRACEMIND_CREDENTIAL_VERSION");

                if (!(version instanceof Long credentialVersion)) {
                    throw new ResponseStatusException(
                            org.springframework.http.HttpStatus.UNAUTHORIZED,
                            "Invalid credentials or session");
                }

                accounts.validateSession(
                        authentication.getName(),
                        credentialVersion);

            } catch (ResponseStatusException failure) {

                if (failure.getStatusCode().value() != 401) {
                    throw failure;
                }

                new SecurityContextLogoutHandler().logout(
                        request, response, authentication);

                response.setStatus(401);
                response.setHeader(
                        "Cache-Control", "no-store");
                response.setContentType("application/json");

                response.getWriter().write(
                        "{\"status\":401,"
                        + "\"message\":\"Session is no longer valid\"}");

                return;
            }
        }

        chain.doFilter(request, response);
    }
}
