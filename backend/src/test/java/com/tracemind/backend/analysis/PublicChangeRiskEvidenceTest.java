package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PublicChangeRiskEvidenceTest {

    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);

    private static final String REPO =
            "https://api.github.com/repos/acme/demo";

    private record Fixture(
            ChangeRiskAnalysisService service,
            RepositorySnapshotFactory snapshotFactory,
            MockRestServiceServer server) {}

    private Fixture fixture() {
        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        RepositorySnapshotFactory snapshotFactory =
                new RepositorySnapshotFactory(
                        builder, null, true);

        DependencyAnalysisService dependencyService =
                new DependencyAnalysisService() {
                    @Override
                    public Map<String, Object> analyze(
                            String owner,
                            String repo,
                            String ref) {

                        throw new AssertionError(
                                "Legacy authenticated retrieval must not run.");
                    }
                };

        ChangeRiskAnalysisService service =
                new ChangeRiskAnalysisService(
                        RestClient.builder(),
                        new RiskScoringService(),
                        dependencyService,
                        null
                );

        return new Fixture(service, snapshotFactory, server);
    }

    private void expect(
            Fixture fixture,
            String url,
            String json) {

        fixture.server()
                .expect(requestTo(url))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(
                        json, MediaType.APPLICATION_JSON));
    }

    private void publicRepository(Fixture fixture) {
        expect(fixture, REPO, """
                {
                  "private":false,
                  "visibility":"public",
                  "default_branch":"main"
                }
                """);
    }

    private Map<?, ?> analyze(Fixture fixture) {

        Map<String, Object> result =
                fixture.service().analyzePublicEvidence(
                        "acme",
                        "demo",
                        BASE,
                        HEAD,
                        "PULL_REQUEST",
                        List.of(Map.of(
                                "filename", "src/App.ts",
                                "status", "modified",
                                "additions", 1,
                                "deletions", 0,
                                "changes", 1
                        )),
                        fixture.snapshotFactory()
                );

        assertEquals(1, result.get("changedFileCount"));

        assertInstanceOf(
                Map.class,
                result.get("dependencyImpact")
        );

        return (Map<?, ?>) result.get("dependencyImpact");
    }

    @Test
    void usesPublicSnapshotInsteadOfAuthenticatedRetrieval() {

        Fixture fixture = fixture();

        publicRepository(fixture);

        expect(
                fixture,
                REPO + "/git/trees/" + BASE + "?recursive=1",
                """
                {"tree":[],"truncated":false}
                """
        );

        Map<?, ?> impact = analyze(fixture);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(BASE, impact.get("analyzedRef"));
        assertEquals(true, impact.get("graphCoverageComplete"));
        assertEquals(false, impact.get("blobBudgetExhausted"));
        assertEquals(0, impact.get("blobRequestCount"));

        fixture.server().verify();
    }

    @Test
    void recommendsTestsFromSharedRepositorySnapshot() {
        Fixture fixture = fixture();

        publicRepository(fixture);

        expect(
                fixture,
                REPO + "/git/trees/" + BASE + "?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-source",
                      "size": 100
                    },
                    {
                      "path": "src/App.test.ts",
                      "type": "blob",
                      "sha": "app-test",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectBlob(
                fixture,
                "app-test",
                "import { app } from './App';\n"
                + "export const result = app();"
        );

        expectBlob(
                fixture,
                "app-source",
                "export function app() { return true; }"
        );

        Map<String, Object> result =
                fixture.service().analyzePublicEvidence(
                        "acme",
                        "demo",
                        BASE,
                        HEAD,
                        "PULL_REQUEST",
                        List.of(Map.of(
                                "filename", "src/App.ts",
                                "status", "modified",
                                "additions", 1,
                                "deletions", 0,
                                "changes", 1
                        )),
                        fixture.snapshotFactory()
                );

        Map<?, ?> impact =
                (Map<?, ?>) result.get("testImpact");

        assertNotNull(impact);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(1, impact.get("candidateTestCount"));
        assertEquals(1, impact.get("recommendedTestCount"));

        List<?> tests =
                (List<?>) impact.get("recommendedTests");

        Map<?, ?> recommendation =
                (Map<?, ?>) tests.getFirst();

        assertEquals(
                "src/App.test.ts",
                recommendation.get("file")
        );

        assertEquals(2, recommendation.get("priority"));

        assertEquals(
                List.of("DIRECT_DEPENDENCY", "NAMING_MATCH"),
                recommendation.get("reasons")
        );

        assertEquals(
                List.of("src/App.ts"),
                recommendation.get("relatedChangedFiles")
        );

        Map<?, ?> dependencies =
                (Map<?, ?>) result.get("dependencyImpact");

        assertEquals(2, dependencies.get("blobRequestCount"));

        fixture.server().verify();
    }

    private void expectBlob(
            Fixture fixture,
            String sha,
            String source) {

        String encoded = java.util.Base64.getEncoder()
                .encodeToString(source.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));

        expect(
                fixture,
                REPO + "/git/blobs/" + sha,
                "{\"encoding\":\"base64\",\"content\":\""
                        + encoded + "\"}"
        );
    }

    @Test
    void rejectsPrivateDependencySnapshotWithoutFallback() {

        Fixture fixture = fixture();

        expect(fixture, REPO, """
                {
                  "private":true,
                  "visibility":"private",
                  "default_branch":"main"
                }
                """);

        Map<?, ?> impact = analyze(fixture);

        assertEquals("UNAVAILABLE", impact.get("status"));
        assertNotNull(impact.get("reason"));

        fixture.server().verify();
    }

    @Test
    void reportsIncompleteGraphWhenRepositoryTreeIsTruncated() {

        Fixture fixture = fixture();

        publicRepository(fixture);

        expect(
                fixture,
                REPO + "/git/trees/" + BASE + "?recursive=1",
                """
                {"tree":[],"truncated":true}
                """
        );

        Map<?, ?> impact = analyze(fixture);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(false, impact.get("graphCoverageComplete"));
        assertEquals(false, impact.get("changedFileCoverageComplete"));

        fixture.server().verify();
    }
}
