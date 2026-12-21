package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GitHubClientAuthenticationTest {

    private static final String URL =
            "https://api.github.com/repos/example/project";

    @Test
    void attachesConfiguredToken() {
        verifyAuthentication(" test-token ", true);
    }

    @Test
    void supportsMissingToken() {
        verifyAuthentication(null, false);
    }

    @Test
    void ignoresBlankToken() {
        verifyAuthentication("   ", false);
    }

    @Test
    void authenticatedPullRequestRejectsPrivateRepository() {
        var builder = RepositorySnapshotFactory
                .publicGitHubClient("test-token");

        var server = MockRestServiceServer
                .bindTo(builder).build();

        server.expect(requestTo(URL))
                .andExpect(header(
                        "Authorization", "Bearer test-token"))
                .andRespond(withSuccess(
                        "{\"private\":true,\"visibility\":\"private\"}",
                        MediaType.APPLICATION_JSON));

        var service = new PullRequestEvidenceService(builder);

        var error = assertThrows(
                ResponseStatusException.class,
                () -> service.collect("example", "project", 1));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        server.verify();
    }

    private void verifyAuthentication(
            String token, boolean authenticated) {

        var builder = RepositorySnapshotFactory
                .publicGitHubClient(token);

        var server = MockRestServiceServer
                .bindTo(builder).build();

        var request = server.expect(requestTo(URL));

        if (authenticated) {
            request.andExpect(header(
                    "Authorization", "Bearer test-token"));
        } else {
            request.andExpect(
                    headerDoesNotExist("Authorization"));
        }

        request.andRespond(withSuccess(
                "{}", MediaType.APPLICATION_JSON));

        builder.build().get()
                .uri(URL)
                .retrieve()
                .body(String.class);

        server.verify();
    }
}
