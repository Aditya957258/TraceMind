package com.tracemind.backend.analysis;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PullRequestEvidenceServiceTest {

    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);

    private static final String REPO = "/repos/acme/demo";
    private static final String PR = REPO + "/pulls/7";

    private record Fixture(
            PullRequestEvidenceService service,
            MockRestServiceServer server) {}

    private Fixture fixture() {
        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        return new Fixture(
                new PullRequestEvidenceService(builder),
                server
        );
    }

    private void expect(
            Fixture fixture, String path, String json) {

        fixture.server()
                .expect(requestTo("https://api.github.com" + path))
                .andExpect(method(HttpMethod.GET))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(
                        json, MediaType.APPLICATION_JSON));
    }

    private void publicRepository(Fixture fixture) {
        expect(fixture, REPO, """
                {"private":false,"visibility":"public"}
                """);
    }

    private String metadata(int count, String head) {
        return """
                {
                  "number":7,
                  "title":"Improve application",
                  "state":"open",
                  "draft":false,
                  "changed_files":%d,
                  "base":{"sha":"%s"},
                  "head":{"sha":"%s"}
                }
                """.formatted(count, BASE, head);
    }

    private String files(int start, int count) {
        return IntStream.range(start, start + count)
                .mapToObj(i -> """
                        {
                          "filename":"src/File%d.ts",
                          "status":"modified",
                          "additions":1,
                          "deletions":0,
                          "changes":1
                        }
                        """.formatted(i))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private String page(int number) {
        return PR + "/files?per_page=100&page=" + number;
    }

    private PullRequestEvidenceService.Evidence collect(
            Fixture fixture) {

        return fixture.service().collect("acme", "demo", 7);
    }

    private void assertStatus(
            Fixture fixture, HttpStatus expected) {

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> collect(fixture));

        assertEquals(expected, exception.getStatusCode());
        fixture.server().verify();
    }

    @Test
    void retrievesPublicPullRequestWithoutAuthorization() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(2, HEAD));
        expect(fixture, page(1), files(0, 2));
        expect(fixture, PR, metadata(2, HEAD));

        var evidence = collect(fixture);

        assertEquals("acme/demo", evidence.repository());
        assertEquals(7, evidence.number());
        assertEquals("Improve application", evidence.title());
        assertEquals("open", evidence.state());
        assertFalse(evidence.draft());
        assertEquals(BASE, evidence.baseSha());
        assertEquals(HEAD, evidence.headSha());
        assertEquals(2, evidence.reportedChangedFileCount());
        assertEquals(2, evidence.files().size());
        assertTrue(evidence.fileCoverageComplete());

        fixture.server().verify();
    }

    @Test
    void retrievesMultiplePages() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(101, HEAD));
        expect(fixture, page(1), files(0, 100));
        expect(fixture, page(2), files(100, 1));
        expect(fixture, PR, metadata(101, HEAD));

        var evidence = collect(fixture);

        assertEquals(101, evidence.files().size());
        assertTrue(evidence.fileCoverageComplete());

        fixture.server().verify();
    }

    @Test
    void limitsRetrievalToThreePages() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(350, HEAD));
        expect(fixture, page(1), files(0, 100));
        expect(fixture, page(2), files(100, 100));
        expect(fixture, page(3), files(200, 100));
        expect(fixture, PR, metadata(350, HEAD));

        var evidence = collect(fixture);

        assertEquals(350, evidence.reportedChangedFileCount());
        assertEquals(300, evidence.files().size());
        assertFalse(evidence.fileCoverageComplete());

        fixture.server().verify();
    }

    @Test
    void rejectsPrivateRepositoryBeforePullRequestRetrieval() {
        Fixture fixture = fixture();

        expect(fixture, REPO, """
                {"private":true,"visibility":"private"}
                """);

        assertStatus(fixture, HttpStatus.NOT_FOUND);
    }

    @Test
    void rejectsMissingVisibilityEvidence() {
        Fixture fixture = fixture();

        expect(fixture, REPO, """
                {"private":false}
                """);

        assertStatus(fixture, HttpStatus.NOT_FOUND);
    }

    @Test
    void rejectsConflictingVisibilityEvidence() {
        Fixture fixture = fixture();

        expect(fixture, REPO, """
                {"private":true,"visibility":"public"}
                """);

        assertStatus(fixture, HttpStatus.NOT_FOUND);
    }

    @Test
    void rejectsPullRequestUpdatedDuringRetrieval() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(1, HEAD));
        expect(fixture, page(1), files(0, 1));
        expect(fixture, PR, metadata(1, "c".repeat(40)));

        assertStatus(fixture, HttpStatus.CONFLICT);
    }

    @Test
    void rejectsChangedFileCountUpdatedDuringRetrieval() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(1, HEAD));
        expect(fixture, page(1), files(0, 1));
        expect(fixture, PR, metadata(2, HEAD));

        assertStatus(fixture, HttpStatus.CONFLICT);
    }

    @Test
    void rejectsDuplicatePathsAcrossPages() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(101, HEAD));
        expect(fixture, page(1), files(0, 100));
        expect(fixture, page(2), files(0, 1));

        assertStatus(fixture, HttpStatus.BAD_GATEWAY);
    }

    @Test
    void rejectsInvalidCommitSha() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(1, "main"));

        assertStatus(fixture, HttpStatus.BAD_GATEWAY);
    }

    @Test
    void reportsIncompleteShortPage() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(5, HEAD));
        expect(fixture, page(1), files(0, 2));
        expect(fixture, PR, metadata(5, HEAD));

        var evidence = collect(fixture);

        assertEquals(2, evidence.files().size());
        assertFalse(evidence.fileCoverageComplete());

        fixture.server().verify();
    }

    @Test
    void handlesEmptyPullRequest() {
        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(0, HEAD));
        expect(fixture, PR, metadata(0, HEAD));

        var evidence = collect(fixture);

        assertTrue(evidence.files().isEmpty());
        assertTrue(evidence.fileCoverageComplete());

        fixture.server().verify();
    }

    @Test
    void rejectsInvalidPullRequestNumberBeforeNetworkAccess() {
        Fixture fixture = fixture();

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().collect("acme", "demo", 0));

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        fixture.server().verify();
    }

    @Test
    void rejectsInvalidRepositoryBeforeNetworkAccess() {
        Fixture fixture = fixture();

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().collect("acme", "..", 7));

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        fixture.server().verify();
    }

    @Test
    void mapsRateLimitToTooManyRequests() {
        Fixture fixture = fixture();

        publicRepository(fixture);

        fixture.server()
                .expect(requestTo("https://api.github.com" + PR))
                .andRespond(withStatus(
                        HttpStatus.TOO_MANY_REQUESTS));

        assertStatus(fixture, HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void mapsMissingPullRequestToNotFound() {
        Fixture fixture = fixture();

        publicRepository(fixture);

        fixture.server()
                .expect(requestTo("https://api.github.com" + PR))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertStatus(fixture, HttpStatus.NOT_FOUND);
    }

    @Test
    void mapsUpstreamFailureToBadGateway() {
        Fixture fixture = fixture();

        publicRepository(fixture);

        fixture.server()
                .expect(requestTo("https://api.github.com" + PR))
                .andRespond(withStatus(
                        HttpStatus.INTERNAL_SERVER_ERROR));

        assertStatus(fixture, HttpStatus.BAD_GATEWAY);
    }

    @Test
    void collectsMergeMetadataWithoutAdditionalRequests() {

        Fixture fixture = fixture();

        String json = metadata(0, HEAD).replace(
                "\"draft\":false,",
                "\"draft\":false,"
                + "\"merged\":false,"
                + "\"mergeable\":true,"
                + "\"mergeable_state\":\"clean\",");

        publicRepository(fixture);
        expect(fixture, PR, json);
        expect(fixture, PR, json);

        var evidence = collect(fixture);

        assertEquals(Boolean.FALSE, evidence.merged());
        assertEquals(Boolean.TRUE, evidence.mergeable());
        assertEquals("clean", evidence.mergeableState());
        assertTrue(evidence.draftStatusKnown());

        fixture.server().verify();
    }

    @Test
    void preservesUnknownMergeability() {

        Fixture fixture = fixture();

        String json = metadata(0, HEAD).replace(
                "\"draft\":false,",
                "\"draft\":false,"
                + "\"merged\":false,"
                + "\"mergeable\":null,"
                + "\"mergeable_state\":\"unknown\",");

        publicRepository(fixture);
        expect(fixture, PR, json);
        expect(fixture, PR, json);

        var evidence = collect(fixture);

        assertNull(evidence.mergeable());
        assertEquals("unknown", evidence.mergeableState());

        fixture.server().verify();
    }

    @Test
    void preservesMissingMergeMetadataAsUnknown() {

        Fixture fixture = fixture();

        publicRepository(fixture);
        expect(fixture, PR, metadata(0, HEAD));
        expect(fixture, PR, metadata(0, HEAD));

        var evidence = collect(fixture);

        assertNull(evidence.merged());
        assertNull(evidence.mergeable());
        assertNull(evidence.mergeableState());

        fixture.server().verify();
    }

    @Test
    void rejectsMalformedOptionalMetadataAsUnknown() {

        Fixture fixture = fixture();

        String json = metadata(0, HEAD).replace(
                "\"draft\":false,",
                "\"draft\":\"false\","
                + "\"merged\":\"false\","
                + "\"mergeable\":\"true\","
                + "\"mergeable_state\":\"invalid\",");

        publicRepository(fixture);
        expect(fixture, PR, json);
        expect(fixture, PR, json);

        var evidence = collect(fixture);

        assertNull(evidence.merged());
        assertNull(evidence.mergeable());
        assertNull(evidence.mergeableState());
        assertFalse(evidence.draftStatusKnown());

        fixture.server().verify();
    }

}
