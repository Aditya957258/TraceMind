package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RepositorySnapshotTest {

    private static final String BASE =
            "https://api.github.com/repos/example/project";

    private final RestClient.Builder builder =
            RestClient.builder()
                    .baseUrl("https://api.github.com");

    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();

    private void expectMetadata() {
        server.expect(requestTo(BASE))
                .andRespond(withSuccess(
                        """
                        {
                          "full_name": "example/project",
                          "default_branch": "main"
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));
    }

    private void expectTree(String ref) {
        server.expect(requestTo(
                BASE + "/git/trees/" + ref + "?recursive=1"))
                .andRespond(withSuccess(
                        """
                        {
                          "sha": "tree123",
                          "truncated": false,
                          "tree": []
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));
    }

    @Test
    void reusesMetadataTreeAndBlobResponses() {
        expectMetadata();
        expectTree("main");

        server.expect(requestTo(BASE + "/git/blobs/blob123"))
                .andRespond(withSuccess(
                        """
                        {"content": "aGVsbG8="}
                        """,
                        MediaType.APPLICATION_JSON
                ));

        var snapshot = new RepositorySnapshot(
                builder.build(), "example", "project", null
        );

        assertEquals("main", snapshot.defaultBranch());
        assertEquals("main", snapshot.analyzedRef());
        assertEquals("tree123", snapshot.treeSha());

        assertSame(snapshot.metadata(), snapshot.metadata());
        assertSame(snapshot.tree(), snapshot.tree());

        var first = snapshot.blob("blob123");
        var second = snapshot.blob("blob123");

        assertSame(first, second);
        assertEquals("aGVsbG8=", first.get("content"));

        server.verify();
    }

    @Test
    void supportsExplicitReference() {
        expectMetadata();
        expectTree("feature");

        var snapshot = new RepositorySnapshot(
                builder.build(), "example", "project", "feature"
        );

        assertEquals("main", snapshot.defaultBranch());
        assertEquals("feature", snapshot.analyzedRef());

        server.verify();
    }

    @Test
    void rejectsInvalidMetadata() {
        server.expect(requestTo(BASE))
                .andRespond(withSuccess(
                        "{}",
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(
                ResponseStatusException.class,
                () -> new RepositorySnapshot(
                        builder.build(), "example", "project", null
                )
        );

        server.verify();
    }

    @Test
    void rejectsInvalidTree() {
        expectMetadata();

        server.expect(requestTo(
                BASE + "/git/trees/main?recursive=1"))
                .andRespond(withSuccess(
                        "{}",
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(
                ResponseStatusException.class,
                () -> new RepositorySnapshot(
                        builder.build(), "example", "project", null
                )
        );

        server.verify();
    }

    @Test
    void rejectsBlankBlobShaWithoutRequest() {
        expectMetadata();
        expectTree("main");

        var snapshot = new RepositorySnapshot(
                builder.build(), "example", "project", null
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> snapshot.blob(" ")
        );

        server.verify();
    }
}
