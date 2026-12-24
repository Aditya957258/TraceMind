package com.tracemind.backend.security;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:h2:mem:account_http_security;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"
    }
)
class AccountHttpSecurityIntegrationTest {


    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.tracemind.backend.analysis.PullRequestIntelligenceService
            reportIntelligence;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private static final java.util.concurrent.atomic.AtomicLong
            RATE_CLOCK = new java.util.concurrent.atomic.AtomicLong();

    @org.springframework.boot.test.context.TestConfiguration
    static class RateLimitTestConfiguration {

        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        AuthenticationRateLimits testRateLimits() {
            return new AuthenticationRateLimits(RATE_CLOCK::get);
        }
    }

    @org.junit.jupiter.api.BeforeEach
    void advanceRateLimitWindow() {
        RATE_CLOCK.addAndGet(Duration.ofMinutes(6).toNanos());
    }

    private static final String PASSWORD =
            "TraceMind-Test-Password-2026!";

    private static final String ACCOUNT_HEADER =
            "X-TraceMind-Account";

    private final class Browser {

        final CookieManager cookies =
                new CookieManager(null, CookiePolicy.ACCEPT_ALL);

        final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(cookies)
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpResponse<String> request(
                String method,
                String path,
                Object body,
                String account,
                String csrf) throws Exception {

            var builder = HttpRequest.newBuilder()
                    .uri(URI.create(
                        "http://127.0.0.1:" + port + "/api/v1" + path))
                    .timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json");

            if (account != null) {
                builder.header(ACCOUNT_HEADER, account);
            }

            if (csrf != null) {
                builder.header("X-CSRF-TOKEN", csrf);
            }

            if (body != null) {
                builder.header("Content-Type", "application/json");
            }

            builder.method(method, body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(body)));

            return client.send(
                    builder.build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        String csrf() throws Exception {
            var response = request(
                    "GET", "/auth/csrf", null, null, null);

            status(200, response);

            var json = mapper.readTree(response.body());

            assertEquals("X-CSRF-TOKEN",
                    json.path("headerName").asString());

            String token = json.path("token").asString();

            assertFalse(token.isBlank());
            return token;
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie ->
                        cookie.getName().equalsIgnoreCase("JSESSIONID"))
                    .findFirst()
                    .orElseThrow()
                    .getValue();
        }
    }

    private record Account(String email, String id) {}

    private void status(
            int expected,
            HttpResponse<String> response) {

        assertEquals(expected, response.statusCode(),
                () -> "Unexpected HTTP status for "
                        + response.request().method()
                        + " " + response.uri().getPath());
    }

    private Account register(Browser browser) throws Exception {

        String email = UUID.randomUUID() + "@example.test";

        var response = browser.request(
                "POST", "/auth/register",
                Map.of(
                    "email", email,
                    "displayName", "Security Test",
                    "password", PASSWORD),
                null, browser.csrf());

        status(201, response);

        var json = mapper.readTree(response.body());

        assertFalse(json.has("password"));
        assertFalse(json.has("passwordHash"));

        String id = json.path("id").asString();

        UUID.fromString(id);

        return new Account(email, id);
    }

    private void login(
            Browser browser, Account account) throws Exception {

        var response = browser.request(
                "POST", "/auth/login",
                Map.of(
                    "email", account.email(),
                    "password", PASSWORD),
                null, browser.csrf());

        status(200, response);

        assertEquals(account.id(),
                mapper.readTree(response.body()).path("id").asString());
    }

    private Map<String, String> project() {
        return Map.of(
                "name", "Security Test Repository",
                "repositoryUrl",
                "https://github.com/example/TraceMind");
    }


    private String createWorkspace(
            Browser browser,
            Account account,
            String name) throws Exception {

        var response = browser.request(
                "POST", "/workspaces",
                Map.of("name", name),
                account.id(), browser.csrf());

        status(201, response);

        var json = mapper.readTree(response.body());

        assertEquals(name, json.path("name").asString());
        assertEquals("OWNER", json.path("role").asString());

        String id = json.path("id").asString();
        UUID.fromString(id);

        return id;
    }

    private static final String ANALYSIS_ROUTE =
            "/pull-request-intelligence/example/tracemind/42";

    private void mockAnalysisResponse() {

        org.mockito.Mockito.when(
                reportIntelligence.analyze(
                        "example", "tracemind", 42, false))
                .thenReturn(Map.of("status", "TEST_OK"));
    }

    private void consumeAnalysisAllowance(
            Browser browser, Account account) throws Exception {

        for (int i = 0; i < 10; i++) {
            status(200, browser.request(
                    "GET", ANALYSIS_ROUTE,
                    null, account.id(), null));
        }
    }

    @Test
    void throttlesAuthenticatedAnalysisThroughHttp()
            throws Exception {

        mockAnalysisResponse();

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        consumeAnalysisAllowance(browser, account);

        var denied = browser.request(
                "GET", ANALYSIS_ROUTE,
                null, account.id(), null);

        status(429, denied);

        long retry = Long.parseLong(
                denied.headers().firstValue("Retry-After")
                        .orElseThrow());

        assertTrue(retry >= 1 && retry <= 300);

        assertTrue(denied.headers()
                .firstValue("Cache-Control")
                .orElseThrow().contains("no-store"));

        assertEquals(429,
                mapper.readTree(denied.body())
                        .path("status").asInt());

        status(200, browser.request(
                "GET", "/projects",
                null, account.id(), null));

        org.mockito.Mockito.verify(
                reportIntelligence,
                org.mockito.Mockito.times(10))
                .analyze("example", "tracemind", 42, false);
    }

    @Test
    void isolatesAnalysisAllowanceBetweenAccountsThroughHttp()
            throws Exception {

        mockAnalysisResponse();

        var first = new Browser();
        var firstAccount = register(first);
        login(first, firstAccount);

        consumeAnalysisAllowance(first, firstAccount);

        status(429, first.request(
                "GET", ANALYSIS_ROUTE,
                null, firstAccount.id(), null));

        var second = new Browser();
        var secondAccount = register(second);
        login(second, secondAccount);

        status(200, second.request(
                "GET", ANALYSIS_ROUTE,
                null, secondAccount.id(), null));

        org.mockito.Mockito.verify(
                reportIntelligence,
                org.mockito.Mockito.times(11))
                .analyze("example", "tracemind", 42, false);
    }

    @Test
    void rejectsUnauthorizedAnalysisBeforeConsumingAllowance()
            throws Exception {

        mockAnalysisResponse();

        var browser = new Browser();
        var account = register(browser);

        var anonymous = new Browser();

        for (int i = 0; i < 11; i++) {
            status(401, anonymous.request(
                    "GET", ANALYSIS_ROUTE,
                    null, account.id(), null));
        }

        login(browser, account);

        for (int i = 0; i < 11; i++) {
            status(401, browser.request(
                    "GET", ANALYSIS_ROUTE,
                    null, UUID.randomUUID().toString(), null));
        }

        status(401, browser.request(
                "GET", ANALYSIS_ROUTE,
                null, null, null));

        org.mockito.Mockito.verifyNoInteractions(
                reportIntelligence);

        consumeAnalysisAllowance(browser, account);

        status(429, browser.request(
                "GET", ANALYSIS_ROUTE,
                null, account.id(), null));

        org.mockito.Mockito.verify(
                reportIntelligence,
                org.mockito.Mockito.times(10))
                .analyze("example", "tracemind", 42, false);
    }

    @Test
    void rejectsInvalidCsrfBeforeConsumingAnalysisAllowance()
            throws Exception {

        mockAnalysisResponse();

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        String route = "/workspaces/"
                + UUID.randomUUID()
                + "/projects/"
                + UUID.randomUUID()
                + "/reports/pull-request";

        var payload = Map.of(
                "pullRequestNumber", 42,
                "includeAiReview", false);

        for (int i = 0; i < 11; i++) {
            status(403, browser.request(
                    "POST", route,
                    payload, account.id(), null));
        }

        org.mockito.Mockito.verifyNoInteractions(
                reportIntelligence);

        consumeAnalysisAllowance(browser, account);

        status(429, browser.request(
                "GET", ANALYSIS_ROUTE,
                null, account.id(), null));

        org.mockito.Mockito.verify(
                reportIntelligence,
                org.mockito.Mockito.times(10))
                .analyze("example", "tracemind", 42, false);
    }

    @Test
    void throttlesRepeatedLoginAttemptsThroughHttp() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        String csrf = browser.csrf();

        for (int i = 0; i < 10; i++) {
            status(401, browser.request(
                    "POST", "/auth/login",
                    Map.of(
                        "email", account.email(),
                        "password", "IncorrectPassword123"),
                    null, csrf));
        }

        var denied = browser.request(
                "POST", "/auth/login",
                Map.of(
                    "email", account.email().toUpperCase(
                            java.util.Locale.ROOT),
                    "password", PASSWORD),
                null, csrf);

        status(429, denied);

        assertEquals("300",
                denied.headers().firstValue("Retry-After")
                        .orElseThrow());

        assertTrue(denied.headers()
                .firstValue("Cache-Control")
                .orElseThrow().contains("no-store"));

        var otherBrowser = new Browser();
        var otherAccount = register(otherBrowser);
        login(otherBrowser, otherAccount);
    }

    @Test
    void throttlesRegistrationThroughHttp() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        String csrf = browser.csrf();

        var duplicate = Map.of(
                "email", account.email(),
                "displayName", "Security Test",
                "password", PASSWORD);

        for (int i = 0; i < 29; i++) {
            status(409, browser.request(
                    "POST", "/auth/register",
                    duplicate, null, csrf));
        }

        var denied = browser.request(
                "POST", "/auth/register",
                Map.of(
                    "email", UUID.randomUUID() + "@example.test",
                    "displayName", "Rate Limit Test",
                    "password", PASSWORD),
                null, csrf);

        status(429, denied);

        assertEquals("60",
                denied.headers().firstValue("Retry-After")
                        .orElseThrow());

        assertTrue(denied.headers()
                .firstValue("Cache-Control")
                .orElseThrow().contains("no-store"));

        RATE_CLOCK.addAndGet(Duration.ofMinutes(1).toNanos());

        register(new Browser());
    }

    @Test
    void restoresLoginAfterRateLimitExpires() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        String csrf = browser.csrf();

        var credentials = Map.of(
                "email", account.email(),
                "password", "IncorrectPassword123");

        for (int i = 0; i < 10; i++) {
            status(401, browser.request(
                    "POST", "/auth/login",
                    credentials, null, csrf));
        }

        status(429, browser.request(
                "POST", "/auth/login",
                credentials, null, csrf));

        RATE_CLOCK.addAndGet(Duration.ofMinutes(5).toNanos());

        login(browser, account);
    }

    @Test
    void rejectsAnonymousWorkspaceAccess() throws Exception {

        var browser = new Browser();

        status(401, browser.request(
                "GET", "/workspaces", null, null, null));

        status(401, browser.request(
                "GET", "/workspaces/" + UUID.randomUUID(),
                null, null, null));

        status(401, browser.request(
                "POST", "/workspaces",
                Map.of("name", "Unauthorized Team"),
                null, browser.csrf()));
    }

    @Test
    void requiresCsrfForWorkspaceMutations() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        status(403, browser.request(
                "POST", "/workspaces",
                Map.of("name", "Team"),
                account.id(), null));

        String id = createWorkspace(
                browser, account, "Original");

        status(403, browser.request(
                "POST", "/workspaces/" + id + "/rename",
                Map.of("name", "Unauthorized Change"),
                account.id(), null));

        var response = browser.request(
                "GET", "/workspaces/" + id,
                null, account.id(), null);

        status(200, response);

        assertEquals("Original",
                mapper.readTree(response.body())
                        .path("name").asString());
    }

    @Test
    void createsAndReadsWorkspaceThroughHttp() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        String id = createWorkspace(
                browser, account, "Engineering");

        var response = browser.request(
                "GET", "/workspaces/" + id,
                null, account.id(), null);

        status(200, response);

        var json = mapper.readTree(response.body());

        assertEquals(id, json.path("id").asString());
        assertEquals("Engineering", json.path("name").asString());
        assertEquals("OWNER", json.path("role").asString());
        assertFalse(json.has("passwordHash"));
        assertFalse(json.has("user"));
    }

    @Test
    void listsOnlyOwnWorkspaceMemberships() throws Exception {

        var first = new Browser();
        var second = new Browser();

        var a = register(first);
        var b = register(second);

        login(first, a);
        login(second, b);

        String own = createWorkspace(first, a, "First Team");
        createWorkspace(second, b, "Second Team");

        var response = first.request(
                "GET", "/workspaces",
                null, a.id(), null);

        status(200, response);

        var json = mapper.readTree(response.body());

        assertEquals(1, json.size());
        assertEquals(own, json.get(0).path("id").asString());
    }

    @Test
    void preventsCrossAccountWorkspaceAccess() throws Exception {

        var first = new Browser();
        var second = new Browser();

        var a = register(first);
        var b = register(second);

        login(first, a);
        login(second, b);

        String id = createWorkspace(first, a, "Private Team");

        status(404, second.request(
                "GET", "/workspaces/" + id,
                null, b.id(), null));

        status(404, second.request(
                "POST", "/workspaces/" + id + "/rename",
                Map.of("name", "Unauthorized Change"),
                b.id(), second.csrf()));

        var response = first.request(
                "GET", "/workspaces/" + id,
                null, a.id(), null);

        status(200, response);

        assertEquals("Private Team",
                mapper.readTree(response.body())
                        .path("name").asString());
    }

    @Test
    void ownerCanRenameWorkspaceThroughHttp() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        String id = createWorkspace(
                browser, account, "Original");

        var response = browser.request(
                "POST", "/workspaces/" + id + "/rename",
                Map.of("name", "Updated"),
                account.id(), browser.csrf());

        status(200, response);

        assertEquals("Updated",
                mapper.readTree(response.body())
                        .path("name").asString());

        var persisted = browser.request(
                "GET", "/workspaces/" + id,
                null, account.id(), null);

        status(200, persisted);

        assertEquals("Updated",
                mapper.readTree(persisted.body())
                        .path("name").asString());
    }

    @Test
    void rejectsInvalidWorkspaceNamesThroughHttp() throws Exception {

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        status(400, browser.request(
                "POST", "/workspaces",
                Map.of("name", "   "),
                account.id(), browser.csrf()));

        status(400, browser.request(
                "POST", "/workspaces",
                Map.of("name", "A".repeat(101)),
                account.id(), browser.csrf()));

        status(400, browser.request(
                "POST", "/workspaces",
                Map.of(),
                account.id(), browser.csrf()));

        var response = browser.request(
                "GET", "/workspaces",
                null, account.id(), null);

        status(200, response);
        assertEquals(0, mapper.readTree(response.body()).size());
    }

    @Test
    void rejectsMissingOrMismatchedWorkspaceAccountHeader()
            throws Exception {

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        String wrong = UUID.randomUUID().toString();

        status(401, browser.request(
                "GET", "/workspaces", null, null, null));

        status(401, browser.request(
                "GET", "/workspaces", null, wrong, null));

        status(401, browser.request(
                "POST", "/workspaces",
                Map.of("name", "Wrong Account"),
                wrong, browser.csrf()));

        var response = browser.request(
                "GET", "/workspaces",
                null, account.id(), null);

        status(200, response);
        assertEquals(0, mapper.readTree(response.body()).size());
    }

    @Test
    void allowsExplicitLocalFrontendOrigin() throws Exception {

        var response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                    .uri(URI.create(
                        "http://127.0.0.1:" + port
                        + "/api/v1/auth/register"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Origin", "http://127.0.0.1:5175")
                    .header("Access-Control-Request-Method", "POST")
                    .header("Access-Control-Request-Headers",
                            "content-type,x-csrf-token")
                    .method("OPTIONS",
                            HttpRequest.BodyPublishers.noBody())
                    .build(),
                HttpResponse.BodyHandlers.ofString());

        status(200, response);

        assertEquals("http://127.0.0.1:5175",
                response.headers()
                    .firstValue("Access-Control-Allow-Origin")
                    .orElseThrow());

        assertEquals("true",
                response.headers()
                    .firstValue("Access-Control-Allow-Credentials")
                    .orElseThrow());
    }

    @Test
    void rejectsUntrustedFrontendOrigin() throws Exception {

        var response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                    .uri(URI.create(
                        "http://127.0.0.1:" + port
                        + "/api/v1/auth/register"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Origin", "https://untrusted.example")
                    .header("Access-Control-Request-Method", "POST")
                    .method("OPTIONS",
                            HttpRequest.BodyPublishers.noBody())
                    .build(),
                HttpResponse.BodyHandlers.ofString());

        status(403, response);

        assertTrue(response.headers()
                .firstValue("Access-Control-Allow-Origin")
                .isEmpty());
    }

    @Test
    void rejectsAnonymousDashboardAccess() throws Exception {
        var browser = new Browser();

        status(401, browser.request(
                "GET", "/projects", null, null, null));

        status(401, browser.request(
                "GET", "/auth/me", null, null, null));

        status(200, browser.request(
                "GET", "/health", null, null, null));
    }

    @Test
    void requiresCsrfForRegistration() throws Exception {
        var browser = new Browser();

        status(403, browser.request(
                "POST", "/auth/register",
                Map.of(
                    "email", UUID.randomUUID() + "@example.test",
                    "displayName", "Security Test",
                    "password", PASSWORD),
                null, null));
    }

    @Test
    void rotatesSessionAndRejectsOldCsrfToken() throws Exception {

        var browser = new Browser();
        var account = register(browser);

        String oldToken = browser.csrf();
        String oldSession = browser.sessionId();

        login(browser, account);

        assertNotEquals(oldSession, browser.sessionId());

        status(200, browser.request(
                "GET", "/auth/me", null, null, null));

        status(403, browser.request(
                "POST", "/projects", project(),
                account.id(), oldToken));

        status(403, browser.request(
                "POST", "/projects", project(),
                account.id(), null));

        status(201, browser.request(
                "POST", "/projects", project(),
                account.id(), browser.csrf()));
    }

    @Test
    void rejectsMissingAndMismatchedAccountHeaders()
            throws Exception {

        var browser = new Browser();
        var account = register(browser);

        login(browser, account);

        status(401, browser.request(
                "GET", "/projects", null, null, null));

        status(401, browser.request(
                "GET", "/projects", null,
                UUID.randomUUID().toString(), null));

        status(200, browser.request(
                "GET", "/projects", null, account.id(), null));
    }

    @Test
    void preventsCrossAccountProjectAccess() throws Exception {

        var first = new Browser();
        var second = new Browser();

        var a = register(first);
        var b = register(second);

        login(first, a);
        login(second, b);

        var created = first.request(
                "POST", "/projects", project(),
                a.id(), first.csrf());

        status(201, created);

        long id = mapper.readTree(created.body())
                .path("id").asLong();

        assertTrue(id > 0);

        var list = second.request(
                "GET", "/projects", null, b.id(), null);

        status(200, list);
        assertEquals(0, mapper.readTree(list.body()).size());

        status(404, second.request(
                "GET", "/projects/" + id + "/connection-status",
                null, b.id(), null));

        status(404, second.request(
                "DELETE", "/projects/" + id,
                null, b.id(), second.csrf()));

        status(201, second.request(
                "POST", "/projects", project(),
                b.id(), second.csrf()));

        status(409, first.request(
                "POST", "/projects", project(),
                a.id(), first.csrf()));

        status(204, first.request(
                "DELETE", "/projects/" + id,
                null, a.id(), first.csrf()));
    }

    @Test
    void preventsStaleTabFromUsingAnotherAccount()
            throws Exception {

        var browser = new Browser();

        var a = register(browser);
        var b = register(browser);

        login(browser, a);
        login(browser, b);

        status(401, browser.request(
                "GET", "/projects", null, a.id(), null));

        status(401, browser.request(
                "POST", "/projects", project(),
                a.id(), browser.csrf()));

        status(401, browser.request(
                "POST", "/auth/logout", null,
                a.id(), browser.csrf()));

        var me = browser.request(
                "GET", "/auth/me", null, null, null);

        status(200, me);

        assertEquals(b.id(),
                mapper.readTree(me.body()).path("id").asString());

        var list = browser.request(
                "GET", "/projects", null, b.id(), null);

        status(200, list);
        assertEquals(0, mapper.readTree(list.body()).size());
    }

    @Test
    void logoutInvalidatesSessionAndPreventsCookieReplay()
            throws Exception {

        var browser = new Browser();

        var account = register(browser);

        login(browser, account);

        String session = browser.sessionId();

        status(403, browser.request(
                "POST", "/auth/logout",
                null, account.id(), null));

        status(204, browser.request(
                "POST", "/auth/logout",
                null, account.id(), browser.csrf()));

        status(401, browser.request(
                "GET", "/auth/me", null, null, null));

        var replay = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                    .uri(URI.create(
                        "http://127.0.0.1:" + port + "/api/v1/projects"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Cookie", "JSESSIONID=" + session)
                    .header(ACCOUNT_HEADER, account.id())
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString());

        status(401, replay);
    }

    @Test
    void disabledAccountCannotContinueExistingSession()
            throws Exception {

        var browser = new Browser();
        var account = register(browser);

        login(browser, account);

        assertEquals(1, jdbc.update(
                "UPDATE user_accounts SET enabled = false WHERE id = ?",
                UUID.fromString(account.id())));

        status(401, browser.request(
                "GET", "/projects", null, account.id(), null));

        status(401, browser.request(
                "GET", "/auth/me", null, null, null));
    }

    private String inviteMember(
            Browser browser,
            Account owner,
            String workspaceId,
            Account recipient,
            String role) throws Exception {

        var response = browser.request(
                "POST",
                "/workspaces/" + workspaceId + "/invitations",
                Map.of(
                    "email", recipient.email(),
                    "role", role),
                owner.id(), browser.csrf());

        status(201, response);

        var json = mapper.readTree(response.body());

        assertEquals("PENDING", json.path("status").asString());
        assertEquals(role, json.path("role").asString());

        String id = json.path("id").asString();
        UUID.fromString(id);

        assertTrue(response.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        return id;
    }

    @Test
    void completesWorkspaceInvitationThroughHttp()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var owner = register(first);
        var recipient = register(second);

        login(first, owner);
        login(second, recipient);

        String workspace = createWorkspace(
                first, owner, "Engineering Team");

        String invitation = inviteMember(
                first, owner, workspace, recipient, "MEMBER");

        var pending = first.request(
                "GET",
                "/workspaces/" + workspace + "/invitations",
                null, owner.id(), null);

        status(200, pending);
        assertEquals(1, mapper.readTree(pending.body()).size());

        var inbox = second.request(
                "GET", "/workspace-invitations",
                null, recipient.id(), null);

        status(200, inbox);

        var invitations = mapper.readTree(inbox.body());

        assertEquals(1, invitations.size());
        assertEquals(invitation,
                invitations.get(0).path("id").asString());

        status(404, second.request(
                "GET", "/workspaces/" + workspace,
                null, recipient.id(), null));

        var accepted = second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, recipient.id(), second.csrf());

        status(200, accepted);

        assertEquals("ACCEPTED",
                mapper.readTree(accepted.body())
                        .path("status").asString());

        var joined = second.request(
                "GET", "/workspaces/" + workspace,
                null, recipient.id(), null);

        status(200, joined);

        assertEquals("MEMBER",
                mapper.readTree(joined.body())
                        .path("role").asString());

        var members = second.request(
                "GET", "/workspaces/" + workspace + "/members",
                null, recipient.id(), null);

        status(200, members);
        assertEquals(2, mapper.readTree(members.body()).size());

        status(409, second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, recipient.id(), second.csrf()));
    }

    @Test
    void protectsCollaborationEndpointsWithAuthentication()
            throws Exception {

        var browser = new Browser();
        String workspace = UUID.randomUUID().toString();

        status(401, browser.request(
                "GET", "/workspace-invitations",
                null, null, null));

        status(401, browser.request(
                "GET", "/workspaces/" + workspace + "/members",
                null, null, null));

        status(401, browser.request(
                "POST",
                "/workspace-invitations/"
                    + UUID.randomUUID() + "/accept",
                null, null, browser.csrf()));
    }

    @Test
    void preventsInvitationTheftThroughHttp()
            throws Exception {

        var first = new Browser();
        var second = new Browser();
        var third = new Browser();

        var owner = register(first);
        var recipient = register(second);
        var outsider = register(third);

        login(first, owner);
        login(second, recipient);
        login(third, outsider);

        String workspace = createWorkspace(
                first, owner, "Private Team");

        String invitation = inviteMember(
                first, owner, workspace, recipient, "MEMBER");

        String path = "/workspace-invitations/" + invitation;

        status(404, third.request(
                "POST", path + "/accept",
                null, outsider.id(), third.csrf()));

        status(404, third.request(
                "POST", path + "/decline",
                null, outsider.id(), third.csrf()));

        status(404, third.request(
                "GET", "/workspaces/" + workspace + "/members",
                null, outsider.id(), null));

        var inbox = third.request(
                "GET", "/workspace-invitations",
                null, outsider.id(), null);

        status(200, inbox);
        assertEquals(0, mapper.readTree(inbox.body()).size());

        status(200, second.request(
                "POST", path + "/accept",
                null, recipient.id(), second.csrf()));
    }

    @Test
    void requiresCsrfAndAccountBindingForCollaboration()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var owner = register(first);
        var recipient = register(second);

        login(first, owner);
        login(second, recipient);

        String workspace = createWorkspace(
                first, owner, "Protected Team");

        var body = Map.of(
                "email", recipient.email(),
                "role", "MEMBER");

        status(403, first.request(
                "POST",
                "/workspaces/" + workspace + "/invitations",
                body, owner.id(), null));

        status(401, first.request(
                "POST",
                "/workspaces/" + workspace + "/invitations",
                body, recipient.id(), first.csrf()));

        String invitation = inviteMember(
                first, owner, workspace, recipient, "MEMBER");

        status(403, second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, recipient.id(), null));

        status(401, second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, owner.id(), second.csrf()));

        status(200, second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, recipient.id(), second.csrf()));
    }

    @Test
    void supportsInvitationDeclineAndRevocationThroughHttp()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var owner = register(first);
        var recipient = register(second);

        login(first, owner);
        login(second, recipient);

        String workspace = createWorkspace(
                first, owner, "Invitation Team");

        String invitation = inviteMember(
                first, owner, workspace, recipient, "VIEWER");

        var declined = second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/decline",
                null, recipient.id(), second.csrf());

        status(200, declined);

        assertEquals("DECLINED",
                mapper.readTree(declined.body())
                        .path("status").asString());

        String replacement = inviteMember(
                first, owner, workspace, recipient, "MEMBER");

        var revoked = first.request(
                "POST",
                "/workspaces/" + workspace
                    + "/invitations/" + replacement + "/revoke",
                null, owner.id(), first.csrf());

        status(200, revoked);

        assertEquals("REVOKED",
                mapper.readTree(revoked.body())
                        .path("status").asString());

        status(409, second.request(
                "POST",
                "/workspace-invitations/" + replacement + "/accept",
                null, recipient.id(), second.csrf()));
    }

    @Test
    void protectsMemberRoleChangesAndRemovalThroughHttp()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var owner = register(first);
        var recipient = register(second);

        login(first, owner);
        login(second, recipient);

        String workspace = createWorkspace(
                first, owner, "Role Management Team");

        String invitation = inviteMember(
                first, owner, workspace, recipient, "MEMBER");

        status(200, second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, recipient.id(), second.csrf()));

        String members =
                "/workspaces/" + workspace + "/members/";

        status(403, second.request(
                "POST", members + recipient.id() + "/role",
                Map.of("role", "ADMIN"),
                recipient.id(), second.csrf()));

        status(403, second.request(
                "DELETE", members + owner.id(),
                null, recipient.id(), second.csrf()));

        var promoted = first.request(
                "POST", members + recipient.id() + "/role",
                Map.of("role", "ADMIN"),
                owner.id(), first.csrf());

        status(200, promoted);

        assertEquals("ADMIN",
                mapper.readTree(promoted.body())
                        .path("role").asString());

        status(403, second.request(
                "DELETE", members + owner.id(),
                null, recipient.id(), second.csrf()));

        status(403, first.request(
                "DELETE", members + recipient.id(),
                null, owner.id(), null));

        status(204, first.request(
                "DELETE", members + recipient.id(),
                null, owner.id(), first.csrf()));

        status(404, second.request(
                "GET", "/workspaces/" + workspace,
                null, recipient.id(), null));

        status(404, second.request(
                "GET", "/workspaces/" + workspace + "/members",
                null, recipient.id(), null));
    }



    @Test
    void completesSharedRepositoryWorkflowThroughHttp()
            throws Exception {

        Browser browser = new Browser();
        Account owner = register(browser);
        login(browser, owner);

        String workspaceId = createWorkspace(
                browser, owner, "Shared Repository Team");

        String route = "/workspaces/"
                + workspaceId + "/projects";

        var created = browser.request(
                "POST", route,
                Map.of(
                    "name", "TraceMind",
                    "repositoryUrl",
                    "https://github.com/example/tracemind.git"),
                owner.id(), browser.csrf());

        status(201, created);

        var project = mapper.readTree(created.body());

        String projectId = project.get("id").asString();

        assertEquals(workspaceId,
                project.get("workspaceId").asString());

        assertEquals(
                "https://github.com/example/tracemind",
                project.get("repositoryUrl").asString());

        assertTrue(created.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        var listed = browser.request(
                "GET", route, null, owner.id(), null);

        status(200, listed);

        assertEquals(1, mapper.readTree(listed.body())
                .get("totalElements").asInt());

        status(200, browser.request(
                "GET", route + "/" + projectId,
                null, owner.id(), null));

        status(409, browser.request(
                "POST", route,
                Map.of(
                    "name", "Duplicate",
                    "repositoryUrl",
                    "https://github.com/EXAMPLE/TRACEMIND"),
                owner.id(), browser.csrf()));

        status(204, browser.request(
                "DELETE", route + "/" + projectId,
                null, owner.id(), browser.csrf()));

        status(404, browser.request(
                "GET", route + "/" + projectId,
                null, owner.id(), null));
    }

    @Test
    void protectsSharedRepositoryEndpointsThroughHttp()
            throws Exception {

        Browser browser = new Browser();
        Account owner = register(browser);
        login(browser, owner);

        String workspaceId = createWorkspace(
                browser, owner, "Protected Team");

        String route = "/workspaces/"
                + workspaceId + "/projects";

        var body = Map.of(
                "name", "TraceMind",
                "repositoryUrl",
                "https://github.com/example/tracemind");

        Browser anonymous = new Browser();

        status(401, anonymous.request(
                "GET", route, null, null, null));

        status(403, browser.request(
                "POST", route, body, owner.id(), null));

        status(401, browser.request(
                "GET", route, null, null, null));

        var created = browser.request(
                "POST", route, body,
                owner.id(), browser.csrf());

        status(201, created);

        String projectId = mapper.readTree(created.body())
                .get("id").asString();

        Browser outsiderBrowser = new Browser();
        Account outsider = register(outsiderBrowser);
        login(outsiderBrowser, outsider);

        status(404, outsiderBrowser.request(
                "GET", route,
                null, outsider.id(), null));

        status(404, outsiderBrowser.request(
                "GET", route + "/" + projectId,
                null, outsider.id(), null));

        status(404, outsiderBrowser.request(
                "POST", route, body,
                outsider.id(), outsiderBrowser.csrf()));

        status(404, outsiderBrowser.request(
                "DELETE", route + "/" + projectId,
                null, outsider.id(), outsiderBrowser.csrf()));

        status(403, browser.request(
                "DELETE", route + "/" + projectId,
                null, owner.id(), null));

        status(200, browser.request(
                "GET", route + "/" + projectId,
                null, owner.id(), null));
    }

    @Test
    void enforcesViewerRepositoryPermissionsThroughHttp()
            throws Exception {

        Browser ownerBrowser = new Browser();
        Account owner = register(ownerBrowser);
        login(ownerBrowser, owner);

        String workspaceId = createWorkspace(
                ownerBrowser, owner, "Viewer Team");

        String route = "/workspaces/"
                + workspaceId + "/projects";

        var body = Map.of(
                "name", "TraceMind",
                "repositoryUrl",
                "https://github.com/example/tracemind");

        var created = ownerBrowser.request(
                "POST", route, body,
                owner.id(), ownerBrowser.csrf());

        status(201, created);

        String projectId = mapper.readTree(created.body())
                .get("id").asString();

        Browser viewerBrowser = new Browser();
        Account viewer = register(viewerBrowser);
        login(viewerBrowser, viewer);

        var invitation = ownerBrowser.request(
                "POST",
                "/workspaces/" + workspaceId + "/invitations",
                Map.of("email", viewer.email(), "role", "VIEWER"),
                owner.id(), ownerBrowser.csrf());

        status(201, invitation);

        String invitationId = mapper.readTree(invitation.body())
                .get("id").asString();

        status(200, viewerBrowser.request(
                "POST",
                "/workspace-invitations/" + invitationId + "/accept",
                null, viewer.id(), viewerBrowser.csrf()));

        status(200, viewerBrowser.request(
                "GET", route, null, viewer.id(), null));

        status(200, viewerBrowser.request(
                "GET", route + "/" + projectId,
                null, viewer.id(), null));

        status(403, viewerBrowser.request(
                "POST", route, body,
                viewer.id(), viewerBrowser.csrf()));

        status(403, viewerBrowser.request(
                "DELETE", route + "/" + projectId,
                null, viewer.id(), viewerBrowser.csrf()));
    }


    @Test
    void protectsWorkspaceReportEndpoints() throws Exception {

        Browser browser = new Browser();

        Account owner = register(browser);
        login(browser, owner);

        String workspace = createWorkspace(
                browser, owner, "Report Security Team");

        String reports = "/workspaces/" + workspace + "/reports";

        Browser anonymous = new Browser();

        status(401, anonymous.request(
                "GET", reports, null, null, null));

        status(401, browser.request(
                "GET", reports, null, null, null));

        var response = browser.request(
                "GET", reports, null, owner.id(), null);

        status(200, response);

        var body = mapper.readTree(response.body());

        assertEquals(0, body.get("totalElements").asInt());
        assertTrue(body.get("content").isArray());

        assertTrue(response.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        status(404, browser.request(
                "GET", reports + "/" + java.util.UUID.randomUUID(),
                null, owner.id(), null));

        status(400, browser.request(
                "GET", reports + "?size=51",
                null, owner.id(), null));

        status(403, browser.request(
                "POST", reports + "/compare",
                Map.of(
                    "previousReportId", java.util.UUID.randomUUID(),
                    "currentReportId", java.util.UUID.randomUUID()),
                owner.id(), null));

        status(400, browser.request(
                "POST", reports + "/compare",
                Map.of(),
                owner.id(), browser.csrf()));

        status(404, browser.request(
                "POST", reports + "/compare",
                Map.of(
                    "previousReportId", java.util.UUID.randomUUID(),
                    "currentReportId", java.util.UUID.randomUUID()),
                owner.id(), browser.csrf()));
    }

    @Test
    void preventsOutsiderWorkspaceReportAccess() throws Exception {

        Browser ownerBrowser = new Browser();
        Account owner = register(ownerBrowser);
        login(ownerBrowser, owner);

        String workspace = createWorkspace(
                ownerBrowser, owner, "Private Reports");

        Browser outsiderBrowser = new Browser();
        Account outsider = register(outsiderBrowser);
        login(outsiderBrowser, outsider);

        String root = "/workspaces/" + workspace;

        status(404, outsiderBrowser.request(
                "GET", root + "/reports",
                null, outsider.id(), null));

        status(404, outsiderBrowser.request(
                "GET", root + "/reports/" + java.util.UUID.randomUUID(),
                null, outsider.id(), null));

        status(404, outsiderBrowser.request(
                "POST", root + "/reports/compare",
                Map.of(
                    "previousReportId", java.util.UUID.randomUUID(),
                    "currentReportId", java.util.UUID.randomUUID()),
                outsider.id(), outsiderBrowser.csrf()));

        status(404, outsiderBrowser.request(
                "POST",
                root + "/projects/" + java.util.UUID.randomUUID()
                    + "/reports/pull-request",
                Map.of(
                    "pullRequestNumber", 42,
                    "includeAiReview", true),
                outsider.id(), outsiderBrowser.csrf()));
    }

    @Test
    void enforcesViewerReportPermissionsThroughHttp() throws Exception {

        Browser ownerBrowser = new Browser();
        Account owner = register(ownerBrowser);
        login(ownerBrowser, owner);

        String workspace = createWorkspace(
                ownerBrowser, owner, "Viewer Reports");

        Browser viewerBrowser = new Browser();
        Account viewer = register(viewerBrowser);
        login(viewerBrowser, viewer);

        var invitation = ownerBrowser.request(
                "POST",
                "/workspaces/" + workspace + "/invitations",
                Map.of(
                    "email", viewer.email(),
                    "role", "VIEWER"),
                owner.id(), ownerBrowser.csrf());

        status(201, invitation);

        String invitationId = mapper.readTree(
                invitation.body()).get("id").asString();

        status(200, viewerBrowser.request(
                "POST",
                "/workspace-invitations/" + invitationId + "/accept",
                null, viewer.id(), viewerBrowser.csrf()));

        String root = "/workspaces/" + workspace;

        status(200, viewerBrowser.request(
                "GET", root + "/reports",
                null, viewer.id(), null));

        status(403, viewerBrowser.request(
                "POST",
                root + "/projects/" + java.util.UUID.randomUUID()
                    + "/reports/pull-request",
                Map.of(
                    "pullRequestNumber", 42,
                    "includeAiReview", true),
                viewer.id(), viewerBrowser.csrf()));

        status(404, viewerBrowser.request(
                "POST", root + "/reports/compare",
                Map.of(
                    "previousReportId", java.util.UUID.randomUUID(),
                    "currentReportId", java.util.UUID.randomUUID()),
                viewer.id(), viewerBrowser.csrf()));
    }


    private Map<String, Object> workspaceReportPayload(String head) {

        return Map.of(
                "repository", "example/tracemind",
                "analysisType", "PULL_REQUEST_INTELLIGENCE",
                "reportVersion", "1.0",
                "pullRequest", Map.of(
                        "number", 42,
                        "baseSha", "a".repeat(40),
                        "headSha", head.repeat(40)));
    }

    @Test
    void completesWorkspaceReportWorkflowThroughHttp()
            throws Exception {

        Browser browser = new Browser();
        Account owner = register(browser);
        login(browser, owner);

        String workspace = createWorkspace(
                browser, owner, "Complete Report Workflow");

        String root = "/workspaces/" + workspace;

        var projectResponse = browser.request(
                "POST", root + "/projects",
                Map.of(
                        "name", "TraceMind",
                        "repositoryUrl",
                        "https://github.com/example/tracemind"),
                owner.id(), browser.csrf());

        status(201, projectResponse);

        String projectId = mapper.readTree(
                projectResponse.body()).get("id").asString();

        org.mockito.Mockito.when(
                reportIntelligence.analyze(
                        "example", "tracemind", 42, true))
                .thenReturn(workspaceReportPayload("b"))
                .thenReturn(workspaceReportPayload("c"));

        String generateRoute = root + "/projects/"
                + projectId + "/reports/pull-request";

        var request = Map.of(
                "pullRequestNumber", 42,
                "includeAiReview", true);

        status(403, browser.request(
                "POST", generateRoute,
                request, owner.id(), null));

        var first = browser.request(
                "POST", generateRoute,
                request, owner.id(), browser.csrf());

        status(201, first);

        var firstBody = mapper.readTree(first.body());

        assertEquals("SAVED",
                firstBody.get("status").asString());

        String previous = firstBody.get("reportId").asString();

        UUID.fromString(previous);

        assertTrue(first.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        var second = browser.request(
                "POST", generateRoute,
                request, owner.id(), browser.csrf());

        status(201, second);

        String current = mapper.readTree(
                second.body()).get("reportId").asString();

        assertNotEquals(previous, current);

        var list = browser.request(
                "GET", root + "/reports?size=1",
                null, owner.id(), null);

        status(200, list);

        var listed = mapper.readTree(list.body());

        assertEquals(2, listed.get("totalElements").asInt());
        assertEquals(2, listed.get("totalPages").asInt());
        assertEquals(1, listed.get("content").size());

        var detail = browser.request(
                "GET", root + "/reports/" + current,
                null, owner.id(), null);

        status(200, detail);

        var saved = mapper.readTree(detail.body());

        assertEquals(current, saved.get("id").asString());

        assertEquals(workspace,
                saved.get("workspaceId").asString());

        assertEquals("TEAM",
                saved.get("reportScope").asString());

        assertEquals("example/tracemind",
                saved.get("repository").asString());

        assertTrue(saved.get("report").isObject());

        assertEquals("c".repeat(40),
                saved.get("report")
                     .get("pullRequest")
                     .get("headSha").asString());

        var comparison = browser.request(
                "POST", root + "/reports/compare",
                Map.of(
                        "previousReportId", previous,
                        "currentReportId", current),
                owner.id(), browser.csrf());

        status(200, comparison);

        var compared = mapper.readTree(comparison.body());

        assertEquals("1.0",
                compared.get("comparisonVersion").asString());

        assertTrue(compared.get("advisoryOnly").asBoolean());

        String otherWorkspace = createWorkspace(
                browser, owner, "Separate Report Workspace");

        status(404, browser.request(
                "GET",
                "/workspaces/" + otherWorkspace
                    + "/reports/" + current,
                null, owner.id(), null));

        org.mockito.Mockito.verify(
                reportIntelligence,
                org.mockito.Mockito.times(2))
                .analyze("example", "tracemind", 42, true);
    }


    @Test
    void protectsNotificationEndpoints() throws Exception {

        var anonymous = new Browser();
        String id = UUID.randomUUID().toString();

        status(401, anonymous.request(
                "GET", "/notifications", null, null, null));

        status(401, anonymous.request(
                "GET", "/notifications/unread-count",
                null, null, null));

        status(401, anonymous.request(
                "GET", "/workspaces/" + id + "/activity",
                null, null, null));

        status(401, anonymous.request(
                "POST", "/notifications/" + id + "/read",
                null, null, anonymous.csrf()));

        var browser = new Browser();
        var account = register(browser);
        login(browser, account);

        status(401, browser.request(
                "GET", "/notifications", null, null, null));

        status(401, browser.request(
                "GET", "/notifications", null, id, null));

        status(400, browser.request(
                "GET", "/notifications?size=51",
                null, account.id(), null));

        status(400, browser.request(
                "GET", "/notifications?page=-1",
                null, account.id(), null));
    }

    @Test
    void protectsPrivateNotificationsThroughHttp()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var owner = register(first);
        var recipient = register(second);

        login(first, owner);
        login(second, recipient);

        String workspace = createWorkspace(
                first, owner, "Notification Team");

        inviteMember(
                first, owner, workspace, recipient, "VIEWER");

        var inbox = second.request(
                "GET", "/notifications",
                null, recipient.id(), null);

        status(200, inbox);

        assertTrue(inbox.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        var body = mapper.readTree(inbox.body());

        assertEquals(1, body.get("totalElements").asInt());

        var notification = body.get("content").get(0);

        assertEquals("INVITATION_RECEIVED",
                notification.get("eventType").asString());

        String route = "/notifications/"
                + notification.get("id").asString() + "/read";

        var ownerInbox = first.request(
                "GET", "/notifications",
                null, owner.id(), null);

        status(200, ownerInbox);

        assertEquals(0, mapper.readTree(ownerInbox.body())
                .get("totalElements").asInt());

        status(404, first.request(
                "POST", route,
                null, owner.id(), first.csrf()));

        status(403, second.request(
                "POST", route,
                null, recipient.id(), null));

        status(401, second.request(
                "POST", route,
                null, owner.id(), second.csrf()));

        var read = second.request(
                "POST", route,
                null, recipient.id(), second.csrf());

        status(200, read);

        assertFalse(mapper.readTree(read.body())
                .get("readAt").isNull());

        var count = second.request(
                "GET", "/notifications/unread-count",
                null, recipient.id(), null);

        status(200, count);

        assertEquals(0, mapper.readTree(count.body())
                .get("unreadCount").asInt());
    }

    @Test
    void protectsWorkspaceActivityThroughHttp()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var owner = register(first);
        var viewer = register(second);

        login(first, owner);
        login(second, viewer);

        String workspace = createWorkspace(
                first, owner, "Activity Team");

        String route = "/workspaces/" + workspace + "/activity";

        var created = first.request(
                "GET", route, null, owner.id(), null);

        status(200, created);

        assertEquals(1, mapper.readTree(created.body())
                .get("totalElements").asInt());

        assertTrue(created.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        status(404, second.request(
                "GET", route, null, viewer.id(), null));

        String invitation = inviteMember(
                first, owner, workspace, viewer, "VIEWER");

        status(200, second.request(
                "POST",
                "/workspace-invitations/" + invitation + "/accept",
                null, viewer.id(), second.csrf()));

        var activity = second.request(
                "GET", route, null, viewer.id(), null);

        status(200, activity);

        assertEquals(2, mapper.readTree(activity.body())
                .get("totalElements").asInt());

        status(204, first.request(
                "DELETE",
                "/workspaces/" + workspace + "/members/" + viewer.id(),
                null, owner.id(), first.csrf()));

        status(404, second.request(
                "GET", route, null, viewer.id(), null));
    }


    @Test
    void changesPasswordAndRevokesAllExistingSessions()
            throws Exception {

        var first = new Browser();
        var second = new Browser();

        var account = register(first);

        login(first, account);
        login(second, account);

        String newPassword = "TraceMind-New-Password-2026!";

        var input = Map.of(
                "currentPassword", PASSWORD,
                "newPassword", newPassword);

        status(200, first.request(
                "GET", "/auth/me", null, null, null));

        status(200, second.request(
                "GET", "/auth/me", null, null, null));

        var changed = first.request(
                "POST", "/auth/change-password",
                input, account.id(), first.csrf());

        status(204, changed);

        assertTrue(changed.headers()
                .firstValue("Cache-Control")
                .orElse("").contains("no-store"));

        status(401, first.request(
                "GET", "/auth/me", null, null, null));

        status(401, second.request(
                "GET", "/auth/me", null, null, null));

        var fresh = new Browser();

        status(401, fresh.request(
                "POST", "/auth/login",
                Map.of(
                    "email", account.email(),
                    "password", PASSWORD),
                null, fresh.csrf()));

        var authenticated = fresh.request(
                "POST", "/auth/login",
                Map.of(
                    "email", account.email(),
                    "password", newPassword),
                null, fresh.csrf());

        status(200, authenticated);

        assertEquals(account.id(),
                mapper.readTree(authenticated.body())
                        .path("id").asString());

        status(200, fresh.request(
                "GET", "/auth/me", null, null, null));
    }

    @Test
    void protectsPasswordChangeWithCsrfAndAccountBinding()
            throws Exception {

        var browser = new Browser();
        var account = register(browser);

        login(browser, account);

        var input = Map.of(
                "currentPassword", PASSWORD,
                "newPassword", "TraceMind-New-Password-2026!");

        var anonymous = new Browser();

        status(401, anonymous.request(
                "POST", "/auth/change-password",
                input, account.id(), anonymous.csrf()));

        status(403, browser.request(
                "POST", "/auth/change-password",
                input, account.id(), null));

        status(401, browser.request(
                "POST", "/auth/change-password",
                input, null, browser.csrf()));

        status(401, browser.request(
                "POST", "/auth/change-password",
                input, UUID.randomUUID().toString(),
                browser.csrf()));

        status(401, browser.request(
                "POST", "/auth/change-password",
                Map.of(
                    "currentPassword", "Incorrect-Password!",
                    "newPassword", "TraceMind-New-Password-2026!"),
                account.id(), browser.csrf()));

        status(400, browser.request(
                "POST", "/auth/change-password",
                Map.of(
                    "currentPassword", PASSWORD,
                    "newPassword", PASSWORD),
                account.id(), browser.csrf()));

        status(200, browser.request(
                "GET", "/auth/me", null, null, null));

        var fresh = new Browser();
        login(fresh, account);
    }

    @Test
    void throttlesPasswordChangesAndRestoresAllowance()
            throws Exception {

        var browser = new Browser();
        var account = register(browser);

        login(browser, account);

        var invalid = Map.of(
                "currentPassword", "Incorrect-Password!",
                "newPassword", "TraceMind-New-Password-2026!");

        for (int attempt = 0; attempt < 5; attempt++) {

            status(401, browser.request(
                    "POST", "/auth/change-password",
                    invalid, account.id(), browser.csrf()));
        }

        var limited = browser.request(
                "POST", "/auth/change-password",
                invalid, account.id(), browser.csrf());

        status(429, limited);

        long retryAfter = Long.parseLong(
                limited.headers()
                        .firstValue("Retry-After")
                        .orElseThrow());

        assertTrue(retryAfter > 0);
        assertTrue(retryAfter <= 900);

        var second = new Browser();
        var otherAccount = register(second);

        login(second, otherAccount);

        status(401, second.request(
                "POST", "/auth/change-password",
                invalid, otherAccount.id(), second.csrf()));

        RATE_CLOCK.addAndGet(
                Duration.ofMinutes(16).toNanos());

        status(204, browser.request(
                "POST", "/auth/change-password",
                Map.of(
                    "currentPassword", PASSWORD,
                    "newPassword", "TraceMind-New-Password-2026!"),
                account.id(), browser.csrf()));
    }

}
