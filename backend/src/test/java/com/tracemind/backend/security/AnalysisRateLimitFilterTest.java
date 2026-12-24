package com.tracemind.backend.security;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;

import org.springframework.security.authentication
        .UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority
        .SimpleGrantedAuthority;
import org.springframework.security.core.context
        .SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;

class AnalysisRateLimitFilterTest {

    private final AtomicLong clock = new AtomicLong();

    private final AnalysisRateLimitFilter filter =
            new AnalysisRateLimitFilter(clock::get);

    private final String account = UUID.randomUUID().toString();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String id) {

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        id, null,
                        List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private MockHttpServletResponse request(
            String method, String path) throws Exception {

        var request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);

        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        if (response.getStatus() == 200) {
            assertNotNull(chain.getRequest());
        } else {
            assertNull(chain.getRequest());
        }

        return response;
    }

    @Test
    void enforcesSharedBudgetAcrossAnalysisEndpoints()
            throws Exception {

        authenticate(account);

        for (int i = 0; i < 5; i++) {

            assertEquals(200, request("GET",
                    "/api/v1/analysis/owner/repo").getStatus());

            assertEquals(200, request("GET",
                    "/api/v1/dependencies/owner/repo").getStatus());
        }

        var denied = request("GET",
                "/api/v1/change-risk/owner/repo");

        assertEquals(429, denied.getStatus());
        assertEquals("300", denied.getHeader("Retry-After"));
        assertEquals("no-store", denied.getHeader("Cache-Control"));
        assertTrue(denied.getContentAsString()
                .contains("Analysis rate limit exceeded"));
    }

    @Test
    void isolatesAuthenticatedAccounts() throws Exception {

        authenticate(account);

        for (int i = 0; i < 10; i++) {
            assertEquals(200, request("GET",
                    "/api/v1/analysis/owner/repo").getStatus());
        }

        assertEquals(429, request("GET",
                "/api/v1/analysis/owner/repo").getStatus());

        authenticate(UUID.randomUUID().toString());

        assertEquals(200, request("GET",
                "/api/v1/analysis/owner/repo").getStatus());
    }

    @Test
    void restoresAllowanceAfterExpiration() throws Exception {

        authenticate(account);

        for (int i = 0; i < 10; i++) {
            request("GET", "/api/v1/analysis/owner/repo");
        }

        assertEquals(429, request("GET",
                "/api/v1/analysis/owner/repo").getStatus());

        clock.set(Duration.ofMinutes(5).toNanos());

        assertEquals(200, request("GET",
                "/api/v1/analysis/owner/repo").getStatus());
    }

    @Test
    void rejectsMissingAuthentication() throws Exception {

        assertEquals(401, request("GET",
                "/api/v1/analysis/owner/repo").getStatus());
    }

    @Test
    void rejectsInvalidAccountIdentity() throws Exception {

        authenticate("invalid-account");

        assertEquals(401, request("GET",
                "/api/v1/analysis/owner/repo").getStatus());
    }

    @Test
    void protectsEverySelectedEndpoint() throws Exception {

        var paths = List.of(
                "/api/v1/analysis/a/b",
                "/api/v1/structure/a/b",
                "/api/v1/dependencies/a/b",
                "/api/v1/code-analysis/a/b",
                "/api/v1/change-risk/a/b",
                "/api/v1/repository-intelligence/a/b",
                "/api/v1/pull-request-intelligence/a/b/1",
                "/api/v1/workspaces/a/projects/b/reports/pull-request",
                "/api/v1/report-exports/pull-request");

        for (int i = 0; i < paths.size(); i++) {

            authenticate(UUID.randomUUID().toString());

            String method = i < 7 ? "GET" : "POST";

            for (int j = 0; j < 10; j++) {
                assertEquals(200,
                        request(method, paths.get(i)).getStatus());
            }

            assertEquals(429,
                    request(method, paths.get(i)).getStatus(),
                    paths.get(i));
        }
    }

    @Test
    void excludesNormalDashboardOperations() throws Exception {

        authenticate(account);

        for (int i = 0; i < 20; i++) {

            assertEquals(200, request("GET",
                    "/api/v1/health").getStatus());

            assertEquals(200, request("GET",
                    "/api/v1/projects").getStatus());

            assertEquals(200, request("GET",
                    "/api/v1/workspaces").getStatus());

            assertEquals(200, request("GET",
                    "/api/v1/notifications").getStatus());
        }

        for (int i = 0; i < 10; i++) {
            assertEquals(200, request("GET",
                    "/api/v1/analysis/a/b").getStatus());
        }

        assertEquals(429, request("GET",
                "/api/v1/analysis/a/b").getStatus());
    }
}
