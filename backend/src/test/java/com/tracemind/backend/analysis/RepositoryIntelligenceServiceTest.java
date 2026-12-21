package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RepositoryIntelligenceServiceTest {

    private final RepositoryEvidenceService evidenceService =
            mock(RepositoryEvidenceService.class);

    private final RepositoryIntelligenceService service =
            new RepositoryIntelligenceService(evidenceService);

    private Map<String, Object> evidence() {

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("repository", "example/project");
        result.put("defaultBranch", "main");
        result.put("analyzedRef", "main");
        result.put("treeSha", "tree123");

        result.put("metadata", Map.of(
                "primaryLanguage", "Java",
                "languages", Map.of("Java", 1200)
        ));

        result.put("structure", Map.of(
                "fileCount", 10,
                "directoryCount", 3,
                "summary", Map.of(
                        "topLevelFolders", List.of("src"),
                        "detectedAreas", List.of("Services"),
                        "importantFiles", List.of("pom.xml"),
                        "detectedTechnologies", List.of("Java")
                )
        ));

        result.put("codeAnalysis", Map.of(
                "findingCount", 2,
                "riskScore", 10,
                "riskLevel", "LOW",
                "analyzedFileCount", 5,
                "skippedFileCount", 0,
                "findings", List.of(
                        finding("Long source file", "LOW", 1),
                        finding("Hardcoded credential", "HIGH", 10)
                )
        ));

        result.put("dependencyAnalysis", Map.of(
                "dependencyCount", 8,
                "unresolvedImportCount", 2,
                "analyzedFileCount", 5,
                "sourceFileCount", 5,
                "skippedFileCount", 0
        ));

        result.put("coverage", Map.of(
                "metadata", "AVAILABLE",
                "structure", "AVAILABLE",
                "codeAnalysis", "AVAILABLE",
                "dependencyAnalysis", "AVAILABLE"
        ));

        result.put("blobRequestCount", 5);
        result.put("blobBudgetExhausted", false);
        result.put("treeTruncated", false);

        return result;
    }

    private Map<String, Object> finding(
            String rule, String severity, int line) {

        return Map.of(
                "file", "src/App.java",
                "line", line,
                "severity", severity,
                "rule", rule,
                "explanation", "Observed source finding",
                "recommendation", "Review and correct " + rule
        );
    }

    @Test
    void generatesReportFromCollectedEvidence() {

        when(evidenceService.collect("example", "project", null))
                .thenReturn(evidence());

        var report = service.analyze("example", "project", null);

        assertEquals("example/project", report.get("repository"));
        assertEquals("tree123", report.get("treeSha"));
        assertEquals("DETERMINISTIC", report.get("analysisMode"));

        assertTrue(report.containsKey("architecture"));
        assertTrue(report.containsKey("technologyStack"));
        assertTrue(report.containsKey("repositoryHealth"));
        assertTrue(report.containsKey("technicalDebt"));
        assertTrue(report.containsKey("recommendations"));
        assertTrue(report.containsKey("coverage"));

        verify(evidenceService, times(1))
                .collect("example", "project", null);
    }

    @Test
    void preservesArchitectureAndTechnologyEvidence() {

        var report = service.buildReport(evidence());

        var architecture = (Map<?, ?>) report.get("architecture");
        var technology = (Map<?, ?>) report.get("technologyStack");

        assertEquals(List.of("src"),
                architecture.get("topLevelFolders"));

        assertEquals(10, architecture.get("fileCount"));
        assertEquals("Java", technology.get("primaryLanguage"));

        assertEquals("FILE_PATH_HEURISTIC",
                technology.get("technologyEvidenceType"));
    }

    @Test
    void preservesExistingRiskMetrics() {

        var report = service.buildReport(evidence());
        var health = (Map<?, ?>) report.get("repositoryHealth");

        assertEquals(10, health.get("riskScore"));
        assertEquals("LOW", health.get("riskLevel"));
        assertEquals(2, health.get("findingCount"));
        assertEquals(8, health.get("dependencyCount"));
        assertEquals(2, health.get("unresolvedImportCount"));
    }

    @Test
    void prioritizesRecommendationsWithEvidenceReferences() {

        var report = service.buildReport(evidence());
        var recommendations =
                (List<?>) report.get("recommendations");

        assertEquals(2, recommendations.size());

        var first = (Map<?, ?>) recommendations.get(0);
        var second = (Map<?, ?>) recommendations.get(1);

        assertEquals("HIGH", first.get("severity"));
        assertEquals("CODE-2", first.get("evidenceId"));
        assertEquals("src/App.java", first.get("file"));
        assertEquals(10, first.get("line"));

        assertEquals("LOW", second.get("severity"));
        assertEquals("CODE-1", second.get("evidenceId"));
    }

    @Test
    void separatesMaintainabilityDebtFromOtherFindings() {

        var report = service.buildReport(evidence());
        var debt = (List<?>) report.get("technicalDebt");

        assertEquals(1, debt.size());

        var item = (Map<?, ?>) debt.get(0);

        assertEquals("Long source file", item.get("rule"));
        assertEquals("CODE-1", item.get("evidenceId"));
    }

    @Test
    void doesNotInventMetricsWhenAnalysisIsUnavailable() {

        var input = evidence();

        input.put("codeAnalysis", Map.of());

        input.put("coverage", Map.of(
                "metadata", "AVAILABLE",
                "structure", "AVAILABLE",
                "codeAnalysis", "UNAVAILABLE",
                "dependencyAnalysis", "AVAILABLE"
        ));

        var report = service.buildReport(input);
        var health = (Map<?, ?>) report.get("repositoryHealth");

        assertNull(health.get("riskScore"));
        assertNull(health.get("findingCount"));

        assertEquals(List.of(), report.get("recommendations"));

        assertTrue(((List<?>) report.get("limitations"))
                .contains("codeAnalysis evidence is unavailable."));
    }

    @Test
    void disclosesIncompleteCoverage() {

        var input = evidence();

        input.put("treeTruncated", true);
        input.put("blobBudgetExhausted", true);

        var report = service.buildReport(input);
        var limitations = (List<?>) report.get("limitations");

        assertTrue(limitations.contains(
                "GitHub returned a truncated repository tree."));

        assertTrue(limitations.contains(
                "Source retrieval stopped because of a request limit, deadline, or upstream failure."));
    }

    @Test
    void limitsRecommendationCount() {

        var input = evidence();

        List<Map<String, Object>> findings = new ArrayList<>();

        for (int i = 1; i <= 25; i++) {
            findings.add(finding("Review finding", "LOW", i));
        }

        input.put("codeAnalysis", Map.of(
                "findingCount", 25,
                "findings", findings
        ));

        var report = service.buildReport(input);

        assertEquals(20,
                ((List<?>) report.get("recommendations")).size());
    }

    @Test
    void recommendsReviewOfUnresolvedImports() {

        var input = evidence();

        input.put("dependencyAnalysis", Map.of(
                "unresolvedImportCount", 1,
                "unresolvedImports", List.of(Map.of(
                        "source", "src/App.ts",
                        "import", "./missing"
                ))
        ));

        var report = service.buildReport(input);

        var recommendations =
                (List<?>) report.get("recommendations");

        assertEquals(3, recommendations.size());

        var item = (Map<?, ?>) recommendations.get(2);

        assertEquals("DEP-1", item.get("evidenceId"));
        assertEquals("REVIEW", item.get("severity"));
        assertEquals("src/App.ts", item.get("file"));
        assertNull(item.get("line"));

        assertTrue(String.valueOf(item.get("action"))
                .contains("./missing"));
    }

    @Test
    void classifiesExistingMaintainabilityRules() {

        var input = evidence();

        input.put("codeAnalysis", Map.of(
                "findings", List.of(
                        finding("Long source file", "LOW", 1),
                        finding("TODO/FIXME marker", "LOW", 2),
                        finding("Debug output", "LOW", 3),
                        finding("Potentially empty exception handler",
                                "MEDIUM", 4),
                        finding("Dynamic code evaluation", "HIGH", 5)
                )
        ));

        var report = service.buildReport(input);

        assertEquals(4,
                ((List<?>) report.get("technicalDebt")).size());
    }
}
