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

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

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
                    json.path("headerName").asText());

            String token = json.path("token").asText();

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

        String id = json.path("id").asText();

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
                mapper.readTree(response.body()).path("id").asText());
    }

    private Map<String, String> project() {
        return Map.of(
                "name", "Security Test Repository",
                "repositoryUrl",
                "https://github.com/example/TraceMind");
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
                mapper.readTree(me.body()).path("id").asText());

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
}
