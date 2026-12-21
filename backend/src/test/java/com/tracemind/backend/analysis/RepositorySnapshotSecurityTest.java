package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RepositorySnapshotSecurityTest {

    private static final String BASE =
            "https://api.github.com/repos/example/project";

    private final RestClient.Builder builder =
            RestClient.builder();

    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();

    @Test
    void rejectsPrivateRepositoryBeforeFetchingTree() {
        assertRejected("""
                {
                  "default_branch": "main",
                  "private": true,
                  "visibility": "private"
                }
                """);
    }

    @Test
    void rejectsMissingVisibility() {
        assertRejected("""
                {
                  "default_branch": "main",
                  "private": false
                }
                """);
    }

    @Test
    void rejectsConflictingVisibility() {
        assertRejected("""
                {
                  "default_branch": "main",
                  "private": true,
                  "visibility": "public"
                }
                """);
    }

    @Test
    void acceptsPublicRepositoryWithDedicatedCredential() {
        expectPublicSnapshot(true);

        var factory = new RepositorySnapshotFactory(
                builder, "test-public-token", true);

        var snapshot = factory.create(
                "example", "project", null);

        assertEquals("main", snapshot.analyzedRef());
        assertEquals("tree123", snapshot.treeSha());

        server.verify();
    }

    @Test
    void preservesCachedEvidenceAfterUpstreamFailure() {
        expectPublicSnapshot(false);

        server.expect(requestTo(BASE + "/git/blobs/first"))
                .andRespond(withSuccess("""
                        {"content":"YWJj","encoding":"base64"}
                        """, MediaType.APPLICATION_JSON));

        server.expect(requestTo(BASE + "/git/blobs/second"))
                .andRespond(withStatus(
                        HttpStatus.TOO_MANY_REQUESTS));

        var factory = new RepositorySnapshotFactory(
                builder, null, true);

        var snapshot = factory.create(
                "example", "project", null);

        var first = snapshot.blob("first");

        assertNotNull(first);
        assertNull(snapshot.blob("second"));
        assertNull(snapshot.blob("third"));

        assertEquals(first, snapshot.blob("first"));
        assertEquals(2, snapshot.blobRequestCount());
        assertEquals("UPSTREAM_FAILURE",
                snapshot.blobRetrievalStopReason());
        assertTrue(snapshot.blobBudgetExhausted());

        server.verify();
    }

    @Test
    void enforcesUnauthenticatedBlobBudget() {
        expectPublicSnapshot(false);

        for (int i = 0; i < 40; i++) {
            server.expect(requestTo(
                    BASE + "/git/blobs/blob" + i))
                    .andRespond(withSuccess("""
                            {"content":"YWJj","encoding":"base64"}
                            """, MediaType.APPLICATION_JSON));
        }

        var factory = new RepositorySnapshotFactory(
                builder, null, true);

        var snapshot = factory.create(
                "example", "project", null);

        for (int i = 0; i < 40; i++) {
            assertNotNull(snapshot.blob("blob" + i));
        }

        assertNull(snapshot.blob("overflow"));
        assertEquals(40, snapshot.blobRequestCount());
        assertEquals("REQUEST_LIMIT",
                snapshot.blobRetrievalStopReason());
        assertTrue(snapshot.blobBudgetExhausted());

        server.verify();
    }

    private void assertRejected(String metadata) {
        server.expect(requestTo(BASE))
                .andExpect(header(
                        "Authorization",
                        "Bearer test-public-token"))
                .andRespond(withSuccess(
                        metadata, MediaType.APPLICATION_JSON));

        var factory = new RepositorySnapshotFactory(
                builder, "test-public-token", true);

        var error = assertThrows(
                ResponseStatusException.class,
                () -> factory.create(
                        "example", "project", null));

        assertEquals(
                HttpStatus.NOT_FOUND,
                error.getStatusCode());

        server.verify();
    }

    private void expectPublicSnapshot(boolean authenticated) {
        var metadata = server.expect(requestTo(BASE));

        if (authenticated) {
            metadata.andExpect(header(
                    "Authorization",
                    "Bearer test-public-token"));
        } else {
            metadata.andExpect(
                    headerDoesNotExist("Authorization"));
        }

        metadata.andRespond(withSuccess("""
                {
                  "default_branch": "main",
                  "private": false,
                  "visibility": "public"
                }
                """, MediaType.APPLICATION_JSON));

        server.expect(requestTo(
                BASE + "/git/trees/main?recursive=1"))
                .andRespond(withSuccess("""
                        {
                          "sha": "tree123",
                          "truncated": false,
                          "tree": []
                        }
                        """, MediaType.APPLICATION_JSON));
    }
}
