package com.tracemind.backend.security;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.LongSupplier;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;
import org.springframework.security.core.context
        .SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher
        .PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.http.HttpMethod;
import org.springframework.web.filter.OncePerRequestFilter;

final class AnalysisRateLimitFilter extends OncePerRequestFilter {

    private static final RequestMatcher[] PROTECTED = {

        matcher(HttpMethod.GET, "/api/v1/analysis/*/*"),
        matcher(HttpMethod.GET, "/api/v1/structure/*/*"),
        matcher(HttpMethod.GET, "/api/v1/dependencies/*/*"),
        matcher(HttpMethod.GET, "/api/v1/code-analysis/*/*"),
        matcher(HttpMethod.GET, "/api/v1/change-risk/*/*"),
        matcher(HttpMethod.GET,
                "/api/v1/repository-intelligence/*/*"),
        matcher(HttpMethod.GET,
                "/api/v1/pull-request-intelligence/*/*/*"),
        matcher(HttpMethod.POST,
                "/api/v1/workspaces/*/projects/*/reports/pull-request"),
        matcher(HttpMethod.POST,
                "/api/v1/report-exports/pull-request")
    };

    private final BoundedRateLimiter limiter;

    AnalysisRateLimitFilter() {
        this(System::nanoTime);
    }

    AnalysisRateLimitFilter(LongSupplier ticker) {

        limiter = new BoundedRateLimiter(
                10, Duration.ofMinutes(5), 4096, ticker);
    }

    private static RequestMatcher matcher(
            HttpMethod method, String path) {

        return PathPatternRequestMatcher.withDefaults()
                .matcher(method, path);
    }

    @Override
    protected boolean shouldNotFilter(
            HttpServletRequest request) {

        for (var matcher : PROTECTED) {
            if (matcher.matches(request)) {
                return false;
            }
        }

        return true;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain)
            throws ServletException, IOException {

        var authentication = SecurityContextHolder
                .getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {

            response.setStatus(401);
            response.setHeader("Cache-Control", "no-store");
            return;
        }

        String account;

        try {
            account = UUID.fromString(
                    authentication.getName()).toString();
        } catch (IllegalArgumentException invalid) {
            response.setStatus(401);
            response.setHeader("Cache-Control", "no-store");
            return;
        }

        var decision = limiter.acquire(account);

        if (!decision.allowed()) {

            response.setStatus(429);
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Retry-After",
                    Long.toString(decision.retryAfterSeconds()));

            response.setContentType("application/json");

            response.getWriter().write(
                    "{\"status\":429,"
                    + "\"message\":\"Analysis rate limit exceeded. Retry later.\"}");

            return;
        }

        chain.doFilter(request, response);
    }
}
