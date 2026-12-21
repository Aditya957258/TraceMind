package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RepositorySnapshotAccessTest {

    @Test
    void publicSnapshotDoesNotSendAuthorizationHeader() {

        var builder =
                RepositorySnapshotFactory.publicGitHubClient();

        var server =
                MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo(
                "https://api.github.com/repos/example/private"))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        var factory =
                new RepositorySnapshotFactory(builder, null);

        var error = assertThrows(
                ResponseStatusException.class,
                () -> factory.create(
                        "example", "private", null));

        assertEquals(
                HttpStatus.NOT_FOUND,
                error.getStatusCode());

        server.verify();
    }
}
