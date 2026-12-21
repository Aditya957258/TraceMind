package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RepositorySnapshotFactoryTest {

    private final RestClient.Builder builder = RestClient.builder();

    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();

    private final RepositorySnapshotFactory factory =
            new RepositorySnapshotFactory(builder, "test-token");

    @Test
    void rejectsInvalidOwner() {
        var ex = assertThrows(
                ResponseStatusException.class,
                () -> factory.create("../invalid", "project", null)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        server.verify();
    }

    @Test
    void rejectsInvalidRepository() {
        var ex = assertThrows(
                ResponseStatusException.class,
                () -> factory.create("example", "..", null)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        server.verify();
    }

    @Test
    void rejectsBlankReference() {
        var ex = assertThrows(
                ResponseStatusException.class,
                () -> factory.create("example", "project", " ")
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        server.verify();
    }

    @Test
    void translatesNotFound() {
        verifyGitHubError(HttpStatus.NOT_FOUND, HttpStatus.NOT_FOUND);
    }

    @Test
    void translatesRateLimit() {
        verifyGitHubError(
                HttpStatus.TOO_MANY_REQUESTS,
                HttpStatus.TOO_MANY_REQUESTS
        );
    }

    @Test
    void translatesForbidden() {
        verifyGitHubError(
                HttpStatus.FORBIDDEN,
                HttpStatus.TOO_MANY_REQUESTS
        );
    }

    @Test
    void translatesUpstreamFailure() {
        verifyGitHubError(
                HttpStatus.INTERNAL_SERVER_ERROR,
                HttpStatus.BAD_GATEWAY
        );
    }

    private void verifyGitHubError(
            HttpStatus upstream,
            HttpStatus expected) {

        server.expect(requestTo(
                "https://api.github.com/repos/example/project"))
                .andRespond(withStatus(upstream));

        var ex = assertThrows(
                ResponseStatusException.class,
                () -> factory.create("example", "project", null)
        );

        assertEquals(expected, ex.getStatusCode());
        server.verify();
    }
}
