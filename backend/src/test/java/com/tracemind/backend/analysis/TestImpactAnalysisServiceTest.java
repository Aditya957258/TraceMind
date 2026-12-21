package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TestImpactAnalysisServiceTest {

    private final TestImpactAnalysisService service =
            new TestImpactAnalysisService(
                    new TestFileDiscoveryService());

    @Test
    void ranksChangedDirectTransitiveAndNamingTests() {
        String source = "Auth.java";

        var result = service.analyze(
                List.of(
                        "AuthTest.java",
                        "SecurityTest.java",
                        "ControllerTest.java",
                        "ChangedTest.java"
                ),
                List.of(
                        change(source, "modified"),
                        change("ChangedTest.java", "modified")
                ),
                graph(List.of(impact(
                        source,
                        List.of("SecurityTest.java"),
                        List.of("ControllerTest.java")
                ))),
                true, true
        );

        var tests = recommendations(result);

        assertEquals(4, tests.size());
        assertEquals("ChangedTest.java", tests.get(0).get("file"));
        assertEquals(1, tests.get(0).get("priority"));
        assertEquals("SecurityTest.java", tests.get(1).get("file"));
        assertEquals(2, tests.get(1).get("priority"));
        assertEquals("ControllerTest.java", tests.get(2).get("file"));
        assertEquals(3, tests.get(2).get("priority"));
        assertEquals("AuthTest.java", tests.get(3).get("file"));
        assertEquals(4, tests.get(3).get("priority"));
        assertEquals("AVAILABLE", result.get("status"));
    }

    @Test
    void deduplicatesTestsAndPreservesMultipleReasons() {
        var result = service.analyze(
                List.of("AuthTest.java", "AuthTest.java"),
                List.of(
                        change("Auth.java", "modified"),
                        change("Security.java", "modified")
                ),
                graph(List.of(
                        impact("Auth.java",
                                List.of("AuthTest.java"), List.of()),
                        impact("Security.java",
                                List.of(), List.of("AuthTest.java"))
                )),
                true, true
        );

        var tests = recommendations(result);

        assertEquals(1, tests.size());
        assertEquals(2, tests.getFirst().get("priority"));

        assertEquals(
                List.of(
                        "DIRECT_DEPENDENCY",
                        "NAMING_MATCH",
                        "TRANSITIVE_DEPENDENCY"
                ),
                tests.getFirst().get("reasons")
        );

        assertEquals(
                List.of("Auth.java", "Security.java"),
                tests.getFirst().get("relatedChangedFiles")
        );
    }

    @Test
    void excludesDeletedTests() {
        var result = service.analyze(
                List.of("AuthTest.java"),
                List.of(
                        change("Auth.java", "modified"),
                        change("AuthTest.java", "removed")
                ),
                graph(List.of(impact(
                        "Auth.java",
                        List.of("AuthTest.java"), List.of()
                ))),
                true, true
        );

        assertEquals(0, result.get("recommendedTestCount"));

        assertEquals(
                List.of("AuthTest.java"),
                result.get("removedOrRenamedBaseTests")
        );
    }

    @Test
    void mapsRenamedTestsToCurrentPaths() {
        var result = service.analyze(
                List.of("OldTest.java"),
                List.of(
                        change("Auth.java", "modified"),
                        Map.of(
                                "file", "NewTest.java",
                                "status", "renamed",
                                "baseFile", "OldTest.java"
                        )
                ),
                graph(List.of(impact(
                        "Auth.java",
                        List.of("OldTest.java"), List.of()
                ))),
                true, true
        );

        var tests = recommendations(result);

        assertEquals(1, tests.size());
        assertEquals("NewTest.java", tests.getFirst().get("file"));

        assertEquals(
                List.of("CHANGED_TEST", "DIRECT_DEPENDENCY"),
                tests.getFirst().get("reasons")
        );
    }

    @Test
    void recommendsNewlyAddedTests() {
        var result = service.analyze(
                List.of(),
                List.of(change("NewTest.java", "added")),
                graph(List.of()),
                true, true
        );

        assertEquals(1, result.get("candidateTestCount"));
        assertEquals(1, result.get("recommendedTestCount"));

        assertEquals(
                List.of("CHANGED_TEST"),
                recommendations(result).getFirst().get("reasons")
        );
    }

    @Test
    void matchesRenamedSourceUsingPreviousName() {
        var result = service.analyze(
                List.of("OldServiceTest.java"),
                List.of(Map.of(
                        "file", "NewService.java",
                        "status", "renamed",
                        "baseFile", "OldService.java"
                )),
                graph(List.of()),
                true, true
        );

        assertEquals(1, result.get("recommendedTestCount"));

        assertEquals(
                List.of("NewService.java"),
                recommendations(result).getFirst()
                        .get("relatedChangedFiles")
        );
    }

    @Test
    void preventsCrossLanguageNamingMatches() {
        var result = service.analyze(
                List.of(
                        "AuthTest.java",
                        "Auth.test.ts",
                        "test_Auth.py"
                ),
                List.of(change("Auth.java", "modified")),
                graph(List.of()),
                true, true
        );

        assertEquals(1, result.get("recommendedTestCount"));

        assertEquals(
                "AuthTest.java",
                recommendations(result).getFirst().get("file")
        );
    }

    @Test
    void preservesNamingRecommendationsWithoutGraph() {
        var result = service.analyze(
                List.of("AuthTest.java"),
                List.of(change("Auth.java", "modified")),
                Map.of("status", "UNAVAILABLE"),
                true, true
        );

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("graphCoverageComplete"));
        assertEquals(1, result.get("recommendedTestCount"));
    }

    @Test
    void reportsIncompleteInventory() {
        var result = service.analyze(
                List.of(),
                List.of(),
                graph(List.of()),
                false, true
        );

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("testInventoryComplete"));
    }

    @Test
    void reportsIncompleteChangedFileCoverage() {
        var result = service.analyze(
                List.of(),
                List.of(),
                graph(List.of()),
                true, false
        );

        assertEquals("PARTIAL", result.get("status"));

        assertEquals(
                false, result.get("changedFileCoverageComplete")
        );
    }

    @Test
    void limitsReturnedRecommendations() {
        List<String> tests = IntStream.range(0, 105)
                .mapToObj(i -> "module" + i + "/AuthTest.java")
                .toList();

        var result = service.analyze(
                tests,
                List.of(change("Auth.java", "modified")),
                graph(List.of(impact(
                        "Auth.java", tests, List.of()))),
                true, true
        );

        assertEquals(105, result.get("recommendedTestCount"));
        assertEquals(100, result.get("returnedTestCount"));
        assertEquals(true, result.get("recommendationsTruncated"));
        assertEquals("PARTIAL", result.get("status"));
    }

    @Test
    void handlesRepositoryWithoutTests() {
        var result = service.analyze(
                List.of(),
                List.of(change("README.md", "modified")),
                graph(List.of()),
                true, true
        );

        assertEquals(0, result.get("candidateTestCount"));
        assertEquals(0, result.get("recommendedTestCount"));
        assertEquals(List.of(), result.get("recommendedTests"));
    }

    @Test
    void avoidsNamingMatchesAcrossUnrelatedModules() {
        String source =
                "billing/src/main/java/com/acme/Auth.java";

        String matching =
                "billing/src/test/java/com/acme/AuthTest.java";

        var result = service.analyze(
                List.of(
                        matching,
                        "orders/src/test/java/com/acme/AuthTest.java",
                        "billing/src/test/java/com/other/AuthTest.java"
                ),
                List.of(change(source, "modified")),
                graph(List.of(impact(
                        source, List.of(), List.of()))),
                true, true
        );

        assertEquals(1, result.get("recommendedTestCount"));
        assertEquals(matching,
                recommendations(result).getFirst().get("file"));
    }

    @Test
    void reportsAddedSourceOutsideBaseGraph() {
        var result = service.analyze(
                List.of("AuthTest.java"),
                List.of(change("Auth.java", "added")),
                graph(List.of()),
                true, true
        );

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(false, result.get("graphCoverageComplete"));
        assertEquals(List.of("Auth.java"),
                result.get("addedSourceFiles"));
        assertEquals(1, result.get("recommendedTestCount"));
    }

    @Test
    void reportsUnsupportedDependencyLanguage() {
        var result = service.analyze(
                List.of("test_auth.py"),
                List.of(change("auth.py", "modified")),
                graph(List.of()),
                true, true
        );

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(List.of("auth.py"),
                result.get("unsupportedSourceFiles"));
        assertEquals(1, result.get("recommendedTestCount"));
    }

    @Test
    void reportsChangedSourceMissingFromGraph() {
        var result = service.analyze(
                List.of("AuthTest.java"),
                List.of(change("Auth.java", "modified")),
                graph(List.of()),
                true, true
        );

        assertEquals("PARTIAL", result.get("status"));
        assertEquals(List.of("Auth.java"),
                result.get("unanalyzedSourceFiles"));
    }

    private Map<String, Object> change(
            String file, String status) {

        return Map.of("file", file, "status", status);
    }

    private Map<String, Object> impact(
            String file,
            List<String> direct,
            List<String> transitive) {

        return Map.of(
                "file", file,
                "directDependents", direct,
                "transitiveDependents", transitive
        );
    }

    private Map<String, Object> graph(List<?> impacts) {
        return Map.of(
                "status", "AVAILABLE",
                "graphCoverageComplete", true,
                "changedFileCoverageComplete", true,
                "files", impacts
        );
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> recommendations(
            Map<String, Object> result) {

        return (List<Map<String, Object>>)
                result.get("recommendedTests");
    }
}
