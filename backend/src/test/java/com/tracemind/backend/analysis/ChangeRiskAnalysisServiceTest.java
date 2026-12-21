
package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ChangeRiskAnalysisServiceTest {

    private static class StubDependencyAnalysisService
            extends DependencyAnalysisService {

        private final Map<String, Object> response;
        private final RuntimeException failure;

        StubDependencyAnalysisService(Map<String, Object> response) {
            this(response, null);
        }

        StubDependencyAnalysisService(
                Map<String, Object> response,
                RuntimeException failure) {
            this.response = response;
            this.failure = failure;
        }

        @Override
        public Map<String, Object> analyze(
                String owner,
                String repo,
                String requestedRef) {

            if (failure != null) {
                throw failure;
            }

            return response;
        }
    }

    private record Fixture(
            ChangeRiskAnalysisService service,
            MockRestServiceServer server) {}

    private Fixture createFixture() {
        return createFixture(Map.of(
                "analyzedRef", "main",
                "sourceFiles", List.of(),
                "analyzedFiles", List.of(),
                "impactAnalysis", Map.of(),
                "truncated", false
        ));
    }

    private Fixture createFixture(
            Map<String, Object> dependencyResponse) {

        return createFixture(dependencyResponse, null);
    }

    private Fixture createFixture(
            Map<String, Object> dependencyResponse,
            RuntimeException failure) {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        DependencyAnalysisService dependencyService =
                new StubDependencyAnalysisService(
                        dependencyResponse,
                        failure
                );

        return new Fixture(
                new ChangeRiskAnalysisService(
                        builder,
                        new RiskScoringService(),
                        dependencyService
                ),
                server
        );
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getDependencyImpact(
            Map<String, Object> result) {

        return (Map<String, Object>) result.get("dependencyImpact");
    }

    @Test
    void sendsConfiguredGithubTokenWithCommitComparisonRequest() {
        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        DependencyAnalysisService dependencyService =
                new StubDependencyAnalysisService(Map.of(
                        "analyzedRef", "main",
                        "sourceFiles", List.of(),
                        "analyzedFiles", List.of(),
                        "impactAnalysis", Map.of(),
                        "truncated", false
                ));

        ChangeRiskAnalysisService service =
                new ChangeRiskAnalysisService(
                        builder,
                        new RiskScoringService(),
                        dependencyService,
                        "test-token"
                );

        server.expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": []
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                service.analyze("acme", "demo", "main", "feature");

        assertEquals(
                "AVAILABLE",
                getDependencyImpact(result).get("status")
        );

        server.verify();
    }

    @Test
    void encodesSlashInHeadBranchReferenceForGithubComparison() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...test%2Fchange-risk-smoke"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "diverged",
                          "files": []
                        }
                        """, MediaType.APPLICATION_JSON));

        fixture.service().analyze(
                "acme",
                "demo",
                "main",
                "test/change-risk-smoke"
        );

        fixture.server().verify();
    }

    @Test
    void analyzesChangedFilesAndCalculatesRisk() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/SecurityConfig.java",
                              "status": "modified",
                              "additions": 20,
                              "deletions": 4,
                              "changes": 24
                            },
                            {
                              "filename": "src/App.java",
                              "status": "modified",
                              "additions": 5,
                              "deletions": 2,
                              "changes": 7
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals("acme/demo", result.get("repository"));
        assertEquals("main", result.get("base"));
        assertEquals("feature", result.get("head"));
        assertEquals("ahead", result.get("comparisonStatus"));
        assertEquals(2, result.get("changedFileCount"));
        assertEquals(25, result.get("totalAdditions"));
        assertEquals(6, result.get("totalDeletions"));
        assertEquals(1, result.get("findingCount"));
        assertEquals(10, result.get("riskScore"));
        assertEquals("LOW", result.get("riskLevel"));

        @SuppressWarnings("unchecked")
        var findings =
                (List<Map<String, Object>>) result.get("findings");

        assertEquals(
                "Security-sensitive file changed",
                findings.get(0).get("rule"));
        assertEquals("HIGH", findings.get(0).get("severity"));

        assertEquals(
                "AVAILABLE",
                getDependencyImpact(result).get("status")
        );

        fixture.server().verify();
    }

    @Test
    void returnsAvailablePatchStatusAndCompleteCoverageWithoutExposingPatch() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/Calculator.java",
                              "status": "modified",
                              "additions": 1,
                              "deletions": 0,
                              "changes": 1,
                              "patch": "@@ -1,0 +1 @@\\n+String api_key = \\"TOP_SECRET_SENTINEL\\";"
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> changedFiles =
                (List<Map<String, Object>>) result.get("changedFiles");

        @SuppressWarnings("unchecked")
        Map<String, Object> coverage =
                (Map<String, Object>) result.get("patchCoverage");

        assertEquals(1, changedFiles.size());
        assertEquals("AVAILABLE", changedFiles.get(0).get("patchStatus"));
        assertEquals("COMPLETE", coverage.get("status"));
        assertEquals(1, coverage.get("eligibleFileCount"));
        assertEquals(1, coverage.get("availableFileCount"));
        assertEquals(0, coverage.get("missingPatchCount"));

        assertTrue(!result.toString().contains("TOP_SECRET_SENTINEL"));
        assertTrue(!result.toString().contains("@@ -1,0 +1 @@"));

        fixture.server().verify();
    }

    @Test
    void reportsPartialPatchCoverageWhenComparisonContainsMissingPatch() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/Calculator.java",
                              "status": "modified",
                              "additions": 1,
                              "deletions": 0,
                              "changes": 1,
                              "patch": "@@ -1,0 +1 @@\\n+return calculate();"
                            },
                            {
                              "filename": "src/Service.java",
                              "status": "modified",
                              "additions": 1,
                              "deletions": 0,
                              "changes": 1
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> changedFiles =
                (List<Map<String, Object>>) result.get("changedFiles");

        @SuppressWarnings("unchecked")
        Map<String, Object> coverage =
                (Map<String, Object>) result.get("patchCoverage");

        assertEquals(2, changedFiles.size());
        assertEquals("AVAILABLE", changedFiles.get(0).get("patchStatus"));
        assertEquals("MISSING", changedFiles.get(1).get("patchStatus"));

        assertEquals("PARTIAL", coverage.get("status"));
        assertEquals(2, coverage.get("changedFileCount"));
        assertEquals(1, coverage.get("eligibleFileCount"));
        assertEquals(1, coverage.get("availableFileCount"));
        assertEquals(1, coverage.get("missingPatchCount"));

        assertTrue(!result.toString().contains("return calculate();"));
        assertTrue(!result.toString().contains("@@ -1,0 +1 @@"));

        fixture.server().verify();
    }

    @Test
    void returnsLowRiskWhenNoHeuristicFindingsExist() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/Calculator.java",
                              "status": "modified",
                              "additions": 3,
                              "deletions": 1,
                              "changes": 4
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(0, result.get("findingCount"));
        assertEquals(0, result.get("riskScore"));
        assertEquals("LOW", result.get("riskLevel"));
        assertTrue(((List<?>) result.get("findings")).isEmpty());

        fixture.server().verify();
    }

    @Test
    void rejectsUnsafeComparisonReferencesBeforeCallingGitHub() {
        Fixture fixture = createFixture();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze(
                        "acme", "demo", "main", "../feature"));

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode());

        fixture.server().verify();
    }

    @Test
    void mapsMissingGitHubComparisonsToNotFound() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...missing"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .body("sensitive-upstream-response")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Request-Id", "sensitive-request-id"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze(
                        "acme", "demo", "main", "missing"));

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode());

        fixture.server().verify();
    }

    @Test
    void flagsRootConfigurationChangesAsMediumRisk() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "application.yml",
                              "status": "modified",
                              "additions": 2,
                              "deletions": 1,
                              "changes": 3
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(1, result.get("findingCount"));

        @SuppressWarnings("unchecked")
        var findings =
                (List<Map<String, Object>>) result.get("findings");

        assertEquals(
                "Configuration or dependency file changed",
                findings.get(0).get("rule"));
        assertEquals("MEDIUM", findings.get(0).get("severity"));

        fixture.server().verify();
    }

    @Test
    void flagsRemovedFilesAsMediumRisk() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/LegacyService.java",
                              "status": "removed",
                              "additions": 0,
                              "deletions": 35,
                              "changes": 35
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(1, result.get("findingCount"));

        @SuppressWarnings("unchecked")
        var findings =
                (List<Map<String, Object>>) result.get("findings");

        assertEquals("File removed", findings.get(0).get("rule"));
        assertEquals("MEDIUM", findings.get(0).get("severity"));

        fixture.server().verify();
    }

    @Test
    void flagsLargeChangesAsMediumRisk() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/ReportService.java",
                              "status": "modified",
                              "additions": 180,
                              "deletions": 120,
                              "changes": 300
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(1, result.get("findingCount"));

        @SuppressWarnings("unchecked")
        var findings =
                (List<Map<String, Object>>) result.get("findings");

        assertEquals("Large change", findings.get(0).get("rule"));
        assertEquals("MEDIUM", findings.get(0).get("severity"));

        fixture.server().verify();
    }

    @Test
    void flagsBuildAndCiWorkflowChangesAsMediumRisk() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": ".github/workflows/ci.yml",
                              "status": "modified",
                              "additions": 5,
                              "deletions": 2,
                              "changes": 7
                            },
                            {
                              "filename": "build.gradle",
                              "status": "modified",
                              "additions": 3,
                              "deletions": 1,
                              "changes": 4
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(2, result.get("findingCount"));

        @SuppressWarnings("unchecked")
        var findings =
                (List<Map<String, Object>>) result.get("findings");

        assertEquals("CI workflow changed", findings.get(0).get("rule"));
        assertEquals("MEDIUM", findings.get(0).get("severity"));

        assertEquals(
                "Configuration or dependency file changed",
                findings.get(1).get("rule"));
        assertEquals("MEDIUM", findings.get(1).get("severity"));

        fixture.server().verify();
    }

    @Test
    void includesDirectAndTransitiveDependencyImpact() {

        Map<String, Object> fileImpact = Map.of(
                "directDependents",
                List.of("src/CalculatorService.java"),
                "transitiveDependents",
                List.of("src/ReportService.java")
        );

        Map<String, Object> dependencyResponse = Map.of(
                "analyzedRef", "main",
                "sourceFiles", List.of(
                        "src/Calculator.java",
                        "src/Unanalyzed.java"
                ),
                "analyzedFiles", List.of("src/Calculator.java"),
                "impactAnalysis", Map.of(
                        "src/Calculator.java",
                        fileImpact
                ),
                "sourceFileCount", 150,
                "analyzedFileCount", 100,
                "skippedFileCount", 50,
                "truncated", false,
                "note", "Dependency analysis completed."
        );

        Fixture fixture = createFixture(dependencyResponse);

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/Calculator.java",
                              "status": "modified",
                              "additions": 10,
                              "deletions": 2,
                              "changes": 12
                            },
                            {
                              "filename": "src/Unanalyzed.java",
                              "status": "modified",
                              "additions": 5,
                              "deletions": 0,
                              "changes": 5
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        Map<String, Object> impact = getDependencyImpact(result);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals("main", impact.get("analyzedRef"));
        assertEquals(2, impact.get("changedSourceFileCount"));
        assertEquals(1, impact.get("analyzedChangedFileCount"));
        assertEquals(false, impact.get("changedFileCoverageComplete"));
        assertEquals(1, impact.get("changedFilesWithImpact"));
        assertEquals(1, impact.get("totalDirectDependents"));
        assertEquals(1, impact.get("totalTransitiveDependents"));
        assertEquals(150, impact.get("sourceFileCount"));
        assertEquals(100, impact.get("analyzedFileCount"));
        assertEquals(50, impact.get("skippedFileCount"));
        assertEquals(2, impact.get("uniqueAffectedFileCount"));
        assertEquals(2, impact.get("affectedFilesOutsideChangeSetCount"));
        assertEquals(false, impact.get("advancedMetricsComplete"));
        assertEquals(false, impact.get("truncated"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> impactedFiles =
                (List<Map<String, Object>>) impact.get("files");

        assertEquals(1, impactedFiles.size());

        Map<String, Object> file = impactedFiles.get(0);

        assertEquals("src/Calculator.java", file.get("file"));
        assertEquals(
                List.of("src/CalculatorService.java"),
                file.get("directDependents"));
        assertEquals(
                List.of("src/ReportService.java"),
                file.get("transitiveDependents"));
        assertEquals(2, file.get("impactCount"));

        fixture.server().verify();
    }

    @Test
    void handlesChangedFilesWithoutDependents() {

        Map<String, Object> dependencyResponse = Map.of(
                "analyzedRef", "main",
                "sourceFiles", List.of("src/Calculator.java"),
                "analyzedFiles", List.of("src/Calculator.java"),
                "impactAnalysis", Map.of(
                        "src/Calculator.java",
                        Map.of(
                                "directDependents", List.of(),
                                "transitiveDependents", List.of()
                        )
                ),
                "truncated", false
        );

        Fixture fixture = createFixture(dependencyResponse);

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/Calculator.java",
                              "status": "modified",
                              "additions": 3,
                              "deletions": 1,
                              "changes": 4
                            },
                            {
                              "filename": "README.md",
                              "status": "modified",
                              "additions": 2,
                              "deletions": 1,
                              "changes": 3
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        Map<String, Object> impact = getDependencyImpact(result);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(1, impact.get("changedSourceFileCount"));
        assertEquals(1, impact.get("analyzedChangedFileCount"));
        assertEquals(true, impact.get("changedFileCoverageComplete"));
        assertEquals(0, impact.get("changedFilesWithImpact"));
        assertEquals(0, impact.get("totalDirectDependents"));
        assertEquals(0, impact.get("totalTransitiveDependents"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> impactedFiles =
                (List<Map<String, Object>>) impact.get("files");

        assertEquals(1, impactedFiles.size());
        assertEquals(0, impactedFiles.get(0).get("impactCount"));

        fixture.server().verify();
    }

    @Test
    void reportsIncompleteCoverageWhenRepositoryTreeIsTruncated() {

        Map<String, Object> dependencyResponse = Map.of(
                "analyzedRef", "main",
                "sourceFiles", List.of(),
                "analyzedFiles", List.of(),
                "impactAnalysis", Map.of(),
                "truncated", true
        );

        Fixture fixture = createFixture(dependencyResponse);

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/NotDiscovered.java",
                              "status": "modified",
                              "additions": 2,
                              "deletions": 1,
                              "changes": 3
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        Map<String, Object> impact = getDependencyImpact(result);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(0, impact.get("changedSourceFileCount"));
        assertEquals(0, impact.get("analyzedChangedFileCount"));
        assertEquals(false, impact.get("changedFileCoverageComplete"));
        assertEquals(true, impact.get("truncated"));

        fixture.server().verify();
    }

    @Test
    void preservesRiskAnalysisWhenDependencyAnalysisFails() {

        Fixture fixture = createFixture(
                Map.of(),
                new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Dependency service unavailable"
                )
        );

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/SecurityConfig.java",
                              "status": "modified",
                              "additions": 10,
                              "deletions": 2,
                              "changes": 12
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        // The original PR risk analysis must still succeed.
        assertEquals("acme/demo", result.get("repository"));
        assertEquals(1, result.get("changedFileCount"));
        assertEquals(1, result.get("findingCount"));
        assertEquals(10, result.get("riskScore"));

        // Dependency analysis reports its failure separately.
        Map<String, Object> impact = getDependencyImpact(result);

        assertEquals("UNAVAILABLE", impact.get("status"));
        assertEquals("main", impact.get("analyzedRef"));
        assertEquals(
                "Dependency service unavailable",
                impact.get("reason")
        );

        fixture.server().verify();
    }


    @Test
    void preservesRiskAnalysisWhenUnexpectedDependencyRuntimeExceptionOccurs() {

        Fixture fixture = createFixture(
                Map.of(),
                new IllegalStateException("Unexpected dependency failure")
        );

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/SecurityConfig.java",
                              "status": "modified",
                              "additions": 10,
                              "deletions": 2,
                              "changes": 12
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals("acme/demo", result.get("repository"));
        assertEquals(1, result.get("findingCount"));
        assertEquals(10, result.get("riskScore"));

        Map<String, Object> impact = getDependencyImpact(result);
        assertEquals("UNAVAILABLE", impact.get("status"));
        assertEquals("main", impact.get("analyzedRef"));
        assertEquals(
                "Dependency analysis could not be completed.",
                impact.get("reason")
        );

        fixture.server().verify();
    }

    @Test
    void preservesRiskAnalysisWhenDependencyResponseIsNull() {
        Fixture fixture = createFixture((Map<String, Object>) null);

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/SecurityConfig.java",
                              "status": "modified",
                              "additions": 10,
                              "deletions": 2,
                              "changes": 12
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(1, result.get("findingCount"));
        assertEquals(10, result.get("riskScore"));

        Map<String, Object> impact = getDependencyImpact(result);
        assertEquals("UNAVAILABLE", impact.get("status"));
        assertEquals("main", impact.get("analyzedRef"));
        assertEquals(
                "Dependency analysis returned an empty response.",
                impact.get("reason"));

        fixture.server().verify();
    }

    @Test
    void preservesRiskAnalysisWhenDependencyImpactResponseIsMalformed() {
        Fixture fixture = createFixture(Map.of(
                "sourceFiles", List.of("src/SecurityConfig.java"),
                "analyzedFiles", List.of("src/SecurityConfig.java"),
                "impactAnalysis", "unexpected"
        ));

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/SecurityConfig.java",
                              "status": "modified",
                              "additions": 10,
                              "deletions": 2,
                              "changes": 12
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        assertEquals(1, result.get("findingCount"));
        assertEquals(10, result.get("riskScore"));

        Map<String, Object> impact = getDependencyImpact(result);
        assertEquals("UNAVAILABLE", impact.get("status"));
        assertEquals("main", impact.get("analyzedRef"));
        assertEquals(
                "Dependency analysis returned an unexpected response.",
                impact.get("reason"));

        fixture.server().verify();
    }


    @Test
    void usesPreviousFilenameForRenamedFileDependencyImpact() {
        String oldPath = "src/Calculator.java";
        String newPath = "src/new/Calculator.java";

        Map<String, Object> dependencyResponse = Map.of(
                "analyzedRef", "main",
                "sourceFiles", List.of(oldPath),
                "analyzedFiles", List.of(oldPath),
                "impactAnalysis", Map.of(
                        oldPath,
                        Map.of(
                                "directDependents",
                                List.of("src/CalculatorService.java"),
                                "transitiveDependents",
                                List.of("src/ReportService.java")
                        )
                ),
                "truncated", false
        );

        Fixture fixture = createFixture(dependencyResponse);

        fixture.server().expect(requestTo(
                        "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/new/Calculator.java",
                              "previous_filename": "src/Calculator.java",
                              "status": "renamed",
                              "additions": 0,
                              "deletions": 0,
                              "changes": 0
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", "main", "feature");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> changedFiles =
                (List<Map<String, Object>>) result.get("changedFiles");

        assertEquals(newPath, changedFiles.get(0).get("file"));

        Map<String, Object> impact = getDependencyImpact(result);
        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(1, impact.get("changedSourceFileCount"));
        assertEquals(1, impact.get("analyzedChangedFileCount"));
        assertEquals(true, impact.get("changedFileCoverageComplete"));
        assertEquals(1, impact.get("changedFilesWithImpact"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> impactedFiles =
                (List<Map<String, Object>>) impact.get("files");

        assertEquals(1, impactedFiles.size());
        assertEquals(newPath, impactedFiles.get(0).get("file"));
        assertEquals(oldPath, impactedFiles.get(0).get("baseFile"));
        assertEquals(
                List.of("src/CalculatorService.java"),
                impactedFiles.get(0).get("directDependents"));
        assertEquals(
                List.of("src/ReportService.java"),
                impactedFiles.get(0).get("transitiveDependents"));

        fixture.server().verify();
    }


    @Test
    void aggregatesUniqueImpactAcrossRenamedAndModifiedFiles() {
        String a = "src/A.ts";
        String b = "src/B.ts";
        String c = "src/C.ts";
        String d = "src/D.ts";
        String renamed = "src/NewA.ts";

        Fixture fixture = createFixture(Map.of(
                "analyzedRef", "main",
                "sourceFiles", List.of(a, b, c, d),
                "analyzedFiles", List.of(a, b, c, d),
                "truncated", false,
                "sourceFileCount", 4,
                "analyzedFileCount", 4,
                "skippedFileCount", 0,
                "impactAnalysis", Map.of(
                        a, Map.of(
                                "directDependents", List.of(b),
                                "transitiveDependents", List.of(c, d),
                                "dependentDistances", Map.of(
                                        b, 1, c, 2, d, 3
                                ),
                                "maxImpactDepth", 3,
                                "participatesInCycle", true
                        ),
                        b, Map.of(
                                "directDependents", List.of(a, c),
                                "transitiveDependents", List.of(d),
                                "dependentDistances", Map.of(
                                        a, 1, c, 1, d, 2
                                ),
                                "maxImpactDepth", 2,
                                "participatesInCycle", true
                        )
                )
        ));

        fixture.server().expect(requestTo(
                "https://api.github.com/repos/acme/demo/compare/main...feature"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "status": "ahead",
                          "files": [
                            {
                              "filename": "src/NewA.ts",
                              "previous_filename": "src/A.ts",
                              "status": "renamed",
                              "additions": 0,
                              "deletions": 0,
                              "changes": 0
                            },
                            {
                              "filename": "src/B.ts",
                              "status": "modified",
                              "additions": 2,
                              "deletions": 1,
                              "changes": 3
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        Map<String, Object> result =
                fixture.service().analyze(
                        "acme", "demo", "main", "feature"
                );

        Map<String, Object> impact = getDependencyImpact(result);

        assertEquals("AVAILABLE", impact.get("status"));
        assertEquals(3, impact.get("totalDirectDependents"));
        assertEquals(2, impact.get("totalTransitiveDependents"));

        assertEquals(4, impact.get("uniqueAffectedFileCount"));
        assertEquals(
                List.of(a, b, c, d),
                impact.get("affectedFiles")
        );
        assertEquals(
                List.of(c, d),
                impact.get("affectedFilesOutsideChangeSet")
        );
        assertEquals(
                2, impact.get("affectedFilesOutsideChangeSetCount")
        );

        assertEquals(
                Map.of(a, 1, b, 1, c, 1, d, 2),
                impact.get("dependentDistances")
        );

        assertEquals(3, impact.get("maxImpactDepth"));
        assertEquals(
                List.of(b, renamed),
                impact.get("changedFilesInCycles")
        );
        assertEquals(true, impact.get("advancedMetricsComplete"));
        assertEquals(
                "BASE_REFERENCE_STATIC_DEPENDENCIES",
                impact.get("impactScope")
        );

        List<?> files = (List<?>) impact.get("files");
        Map<?, ?> first = (Map<?, ?>) files.get(0);

        assertEquals(renamed, first.get("file"));
        assertEquals(a, first.get("baseFile"));
        assertEquals(
                Map.of(b, 1, c, 2, d, 3),
                first.get("dependentDistances")
        );
        assertEquals(3, first.get("maxImpactDepth"));
        assertEquals(true, first.get("participatesInCycle"));

        fixture.server().verify();
    }

}
