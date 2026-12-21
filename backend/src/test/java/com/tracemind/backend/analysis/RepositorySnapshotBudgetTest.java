package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RepositorySnapshotBudgetTest {

    @Test
    void limitsBlobRequestsAndPreservesCachedResponses() {
        var builder = RestClient.builder()
                .baseUrl("https://api.github.com");

        var server = MockRestServiceServer.bindTo(builder).build();

        String base =
                "https://api.github.com/repos/example/project";

        server.expect(requestTo(base))
                .andRespond(withSuccess(
                        """
                        {"default_branch":"main"}
                        """,
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo(base + "/git/trees/main?recursive=1"))
                .andRespond(withSuccess(
                        """
                        {"sha":"tree123","tree":[],"truncated":false}
                        """,
                        MediaType.APPLICATION_JSON
                ));

        for (int i = 0; i < 130; i++) {
            server.expect(requestTo(base + "/git/blobs/blob" + i))
                    .andRespond(withSuccess(
                            """
                            {"content":"aGVsbG8="}
                            """,
                            MediaType.APPLICATION_JSON
                    ));
        }

        var snapshot = new RepositorySnapshot(
                builder.build(), "example", "project", null
        );

        for (int i = 0; i < 130; i++) {
            assertNotNull(snapshot.blob("blob" + i));
        }

        assertEquals(130, snapshot.blobRequestCount());
        assertFalse(snapshot.blobBudgetExhausted());
        assertEquals("NONE",
                snapshot.blobRetrievalStopReason());

        assertNull(snapshot.blob("overflow"));
        assertTrue(snapshot.blobBudgetExhausted());
        assertEquals("REQUEST_LIMIT",
                snapshot.blobRetrievalStopReason());

        assertNotNull(snapshot.blob("blob0"));
        assertEquals(130, snapshot.blobRequestCount());

        server.verify();
    }

    @Test
    void stopsUncachedRetrievalAtDeadline() {
        var clock = new java.util.concurrent.atomic.AtomicLong();

        var builder = RestClient.builder()
                .baseUrl("https://api.github.com");

        var server = MockRestServiceServer.bindTo(builder).build();

        String base =
                "https://api.github.com/repos/example/project";

        server.expect(requestTo(base))
                .andRespond(withSuccess(
                        """
                        {"default_branch":"main"}
                        """,
                        MediaType.APPLICATION_JSON));

        server.expect(requestTo(
                base + "/git/trees/main?recursive=1"))
                .andRespond(withSuccess(
                        """
                        {"sha":"tree123","tree":[]}
                        """,
                        MediaType.APPLICATION_JSON));

        server.expect(requestTo(base + "/git/blobs/cached"))
                .andRespond(withSuccess(
                        """
                        {"content":"aGVsbG8="}
                        """,
                        MediaType.APPLICATION_JSON));

        var snapshot = new RepositorySnapshot(
                builder.build(), "example", "project",
                null, false, 130, clock::get);

        assertNotNull(snapshot.blob("cached"));

        clock.set(java.time.Duration.ofSeconds(60).toNanos());

        assertNull(snapshot.blob("uncached"));
        assertEquals("DEADLINE",
                snapshot.blobRetrievalStopReason());

        assertTrue(snapshot.blobBudgetExhausted());
        assertNotNull(snapshot.blob("cached"));
        assertNull(snapshot.blob("another"));
        assertEquals(1, snapshot.blobRequestCount());

        server.verify();
    }
}
