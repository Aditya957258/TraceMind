package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PullRequestReviewEvidenceCatalogTest {

    private final PullRequestReviewEvidenceCatalog catalog =
            new PullRequestReviewEvidenceCatalog();

    private Map<String, Object> finding(String severity) {
        return Map.of(
                "file", "src/App.java",
                "severity", severity,
                "rule", "Example risk",
                "explanation", "Example explanation",
                "recommendation", "Review the change"
        );
    }

    private Map<String, Object> report(List<?> findings) {
        return Map.of(
                "changeRisk", Map.of(
                        "findings", findings,
                        "aiAnalysis", Map.of(
                                "status", "COMPLETED"),
                        "dependencyImpact", Map.of(
                                "status", "AVAILABLE",
                                "graphCoverageComplete", true,
                                "changedFileCoverageComplete", true,
                                "files", List.of(Map.of(
                                        "file", "src/App.java",
                                        "impactCount", 2,
                                        "directDependents",
                                            List.of("src/B.java"),
                                        "transitiveDependents",
                                            List.of("src/C.java"),
                                        "maxImpactDepth", 2,
                                        "participatesInCycle", false
                                ))
                        )
                ),
                "coverage", Map.of(
                        "fileCoverageComplete", true,
                        "patchCoverage",
                            Map.of("status", "COMPLETE")
                ),
                "testImpact", Map.of(
                        "status", "AVAILABLE",
                        "recommendedTests", List.of(Map.of(
                                "file", "src/AppTest.java",
                                "priority", 2,
                                "reasons",
                                    List.of("DIRECT_DEPENDENCY"),
                                "relatedChangedFiles",
                                    List.of("src/App.java")
                        ))
                )
        );
    }

    private List<Map<String, Object>> category(
            List<Map<String, Object>> items,
            String category) {

        return items.stream()
                .filter(item -> category.equals(
                        item.get("category")))
                .toList();
    }

    @Test
    void createsRiskEvidence() {
        var items = catalog.build(
                report(List.of(finding("HIGH"))));

        var risk = category(items, "RISK_FINDING").getFirst();

        assertEquals("RISK-1", risk.get("evidenceId"));
        assertEquals("HIGH", risk.get("severity"));
        assertEquals("src/App.java", risk.get("file"));
        assertEquals("Example risk", risk.get("rule"));
    }

    @Test
    void prioritizesCriticalAndHighFindings() {
        var items = catalog.build(report(List.of(
                finding("LOW"),
                finding("HIGH"),
                finding("CRITICAL"),
                finding("MEDIUM")
        )));

        assertEquals("CRITICAL",
                items.get(0).get("severity"));
        assertEquals("HIGH",
                items.get(1).get("severity"));
    }

    @Test
    void preservesValidatedAiMetadataWithoutQuote() {

        var ai = Map.ofEntries(
                Map.entry("file", "src/Auth.java"),
                Map.entry("severity", "HIGH"),
                Map.entry("rule", "Credential exposure"),
                Map.entry("category", "SECURITY"),
                Map.entry("source", "AI"),
                Map.entry("confidence", 0.95),
                Map.entry("line", 42),
                Map.entry("evidence", Map.of(
                        "line", 42,
                        "quote", "QUOTE_MUST_NOT_BE_COPIED"))
        );

        var items = catalog.build(report(List.of(ai)));
        var risk = category(items, "RISK_FINDING").getFirst();

        assertEquals("AI", risk.get("source"));
        assertEquals("SECURITY", risk.get("riskCategory"));
        assertEquals("RISK_FINDING", risk.get("category"));
        assertEquals(0.95, risk.get("confidence"));
        assertEquals(42, risk.get("line"));
        assertEquals(Map.of("line", 42), risk.get("evidence"));

        assertFalse(items.toString()
                .contains("QUOTE_MUST_NOT_BE_COPIED"));
    }

    @Test
    void excludesInvalidAiConfidenceAndMismatchedEvidence() {

        var ai = Map.of(
                "file", "src/Auth.java",
                "severity", "HIGH",
                "rule", "Example risk",
                "source", "AI",
                "confidence", 95,
                "line", 42,
                "evidence", Map.of("line", 43)
        );

        var risk = category(
                catalog.build(report(List.of(ai))),
                "RISK_FINDING").getFirst();

        assertFalse(risk.containsKey("confidence"));
        assertFalse(risk.containsKey("evidence"));
    }

    @Test
    void createsDependencyImpactEvidence() {

        var impact = category(
                catalog.build(report(List.of())),
                "DEPENDENCY_IMPACT").getFirst();

        assertEquals("IMPACT-1", impact.get("evidenceId"));
        assertEquals(2, impact.get("affectedFileCount"));
        assertEquals(2, impact.get("maxImpactDepth"));

        assertEquals(List.of("src/B.java"),
                impact.get("directDependents"));

        assertEquals(List.of("src/C.java"),
                impact.get("transitiveDependents"));
    }

    @Test
    void createsTestRecommendationEvidence() {

        var test = category(
                catalog.build(report(List.of())),
                "TEST_RECOMMENDATION").getFirst();

        assertEquals("TEST-1", test.get("evidenceId"));
        assertEquals("src/AppTest.java", test.get("file"));
        assertEquals(2, test.get("testPriority"));
        assertEquals(1, test.get("relatedChangedFileCount"));
    }

    @Test
    void doesNotInventCoverageWarningsForCompleteReport() {

        assertTrue(category(
                catalog.build(report(List.of())),
                "COVERAGE_LIMITATION").isEmpty());
    }

    @Test
    void reportsMissingCoverageConservatively() {

        var items = catalog.build(Map.of());

        var coverage = category(items, "COVERAGE_LIMITATION");

        assertEquals(5, coverage.size());

        assertEquals(5, coverage.stream()
                .map(item -> item.get("evidenceId"))
                .distinct().count());
    }

    @Test
    void ignoresMalformedRiskFindings() {

        var items = catalog.build(report(List.of(
                "invalid",
                Map.of("severity", "HIGH"),
                finding("UNKNOWN"),
                finding("HIGH")
        )));

        assertEquals(1,
                category(items, "RISK_FINDING").size());
    }

    @Test
    void limitsRiskEvidenceToOneHundredItems() {

        List<Map<String, Object>> findings =
                new ArrayList<>();

        for (int i = 0; i < 120; i++) {
            findings.add(finding("LOW"));
        }

        findings.add(finding("CRITICAL"));

        var risks = category(
                catalog.build(report(findings)),
                "RISK_FINDING");

        assertEquals(100, risks.size());
        assertEquals("CRITICAL",
                risks.getFirst().get("severity"));
    }

    @Test
    void assignsUniqueEvidenceIdentifiers() {

        var items = catalog.build(report(List.of(
                finding("HIGH"),
                finding("MEDIUM"),
                finding("LOW")
        )));

        assertEquals(items.size(), items.stream()
                .map(item -> item.get("evidenceId"))
                .distinct().count());
    }

    @Test
    void reportsExactCatalogTruncation() {

        List<Map<String, Object>> findings =
                new ArrayList<>();

        for (int i = 0; i < 120; i++) {
            findings.add(finding("LOW"));
        }

        findings.add(finding("CRITICAL"));

        var result = catalog.buildDetailed(report(findings));

        assertTrue(result.truncated());
        assertEquals(21, result.omittedRiskCount());
        assertEquals(0, result.omittedImpactCount());
        assertEquals(0, result.omittedTestCount());
        assertEquals(21, result.omittedEvidenceCount());
        assertEquals(123, result.availableEvidenceCount());
        assertEquals(102, result.evidence().size());
    }

    @Test
    void doesNotReportTruncationAtExactLimit() {

        List<Map<String, Object>> findings =
                new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            findings.add(finding("HIGH"));
        }

        var result = catalog.buildDetailed(report(findings));

        assertFalse(result.truncated());
        assertEquals(0, result.omittedEvidenceCount());
        assertEquals(102, result.availableEvidenceCount());
    }

    @Test
    void excludesMalformedEntriesFromOmittedCount() {

        List<Object> findings = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            findings.add(finding("HIGH"));
        }

        findings.add(Map.of("severity", "LOW"));
        findings.add(finding("UNKNOWN"));

        var result = catalog.buildDetailed(report(findings));

        assertFalse(result.truncated());
        assertEquals(0, result.omittedEvidenceCount());
    }

    @Test
    void reportsEmptyDetailedCatalogForNullReport() {

        var result = catalog.buildDetailed(null);

        assertTrue(result.evidence().isEmpty());
        assertFalse(result.truncated());
        assertEquals(0, result.availableEvidenceCount());
    }

    @Test
    void handlesNullReport() {
        assertTrue(catalog.build(null).isEmpty());
    }
}
