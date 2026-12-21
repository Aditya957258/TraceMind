package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PullRequestReviewServiceTest {

    private final AiPullRequestReviewerService ai =
            mock(AiPullRequestReviewerService.class);

    private final PullRequestReviewEvidenceCatalog catalog =
            new PullRequestReviewEvidenceCatalog();

    private final PullRequestReviewService service =
            new PullRequestReviewService(catalog, ai);

    private Map<String, Object> finding(
            int number, String severity) {

        return Map.of(
                "file", "src/File" + number + ".java",
                "severity", severity,
                "rule", "Example risk"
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
                                "files", List.of()
                        )
                ),
                "coverage", Map.of(
                        "fileCoverageComplete", true,
                        "patchCoverage",
                                Map.of("status", "COMPLETE")
                ),
                "testImpact", Map.of(
                        "status", "AVAILABLE",
                        "recommendedTests", List.of()
                )
        );
    }

    private Map<?, ?> section(
            Map<String, Object> result, String key) {

        return (Map<?, ?>) result.get(key);
    }

    private List<?> items(
            Map<String, Object> result, String key) {

        return (List<?>) result.get(key);
    }

    private void aiResult(
            String status,
            List<String> ids,
            int submitted,
            int rejected) {

        when(ai.analyze(anyList())).thenReturn(
                new AiPullRequestReviewerService.AnalysisResult(
                        status, ids, submitted, rejected));
    }

    @Test
    void doesNotCallAiWhenNotRequested() {

        var result = service.review(
                report(List.of(finding(1, "HIGH"))),
                false);

        assertEquals("DETERMINISTIC",
                result.get("analysisMode"));

        assertEquals("NOT_REQUESTED",
                section(result, "aiAnalysis").get("status"));

        assertEquals(1,
                items(result, "prioritizedEvidence").size());

        verifyNoInteractions(ai);
    }

    @Test
    void preservesAcceptedAiPriorityOrder() {

        aiResult("COMPLETED",
                List.of("RISK-2", "RISK-1"), 2, 0);

        var result = service.review(report(List.of(
                finding(1, "HIGH"),
                finding(2, "LOW")
        )), true);

        assertEquals("AI_ASSISTED",
                result.get("analysisMode"));

        var priorities = items(result, "prioritizedEvidence");

        assertEquals("RISK-2",
                ((Map<?, ?>) priorities.getFirst())
                        .get("evidenceId"));

        assertEquals(2,
                section(result, "aiAnalysis")
                        .get("acceptedSelectionCount"));
    }

    @Test
    void fillsUnusedPrioritySlotsDeterministically() {

        aiResult("COMPLETED", List.of("RISK-2"), 3, 0);

        var result = service.review(report(List.of(
                finding(1, "HIGH"),
                finding(2, "MEDIUM"),
                finding(3, "LOW")
        )), true);

        assertEquals(3,
                items(result, "prioritizedEvidence").size());

        assertEquals(1,
                section(result, "aiAnalysis")
                        .get("acceptedSelectionCount"));
    }

    @Test
    void fallsBackWhenAiFails() {

        aiResult("FAILED", List.of(), 2, 0);

        var result = service.review(report(List.of(
                finding(1, "HIGH"),
                finding(2, "LOW")
        )), true);

        assertEquals("DETERMINISTIC",
                result.get("analysisMode"));

        assertEquals("FAILED",
                section(result, "aiAnalysis").get("status"));

        assertEquals(2,
                items(result, "prioritizedEvidence").size());
    }

    @Test
    void fallsBackWhenAiReturnsNoSelections() {

        aiResult("COMPLETED", List.of(), 1, 0);

        var result = service.review(
                report(List.of(finding(1, "HIGH"))),
                true);

        assertEquals("DETERMINISTIC",
                result.get("analysisMode"));

        assertEquals(1,
                items(result, "prioritizedEvidence").size());
    }

    @Test
    void excludesUnknownAndDuplicateEvidenceIds() {

        aiResult("PARTIAL",
                List.of("UNKNOWN", "RISK-1", "RISK-1"),
                1, 2);

        var result = service.review(
                report(List.of(finding(1, "HIGH"))),
                true);

        assertEquals(1,
                items(result, "prioritizedEvidence").size());

        assertEquals(1,
                section(result, "aiAnalysis")
                        .get("acceptedSelectionCount"));
    }

    @Test
    void retainsHighSeverityFindingsOutsidePriorityLimit() {

        var findings = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> finding(i, "HIGH"))
                .toList();

        var result = service.review(report(findings), false);

        assertEquals(8,
                items(result, "prioritizedEvidence").size());

        assertEquals(20,
                items(result, "highSeverityFindings").size());
    }

    @Test
    void exposesCoverageWarningsIndependently() {

        var result = service.review(Map.of(), false);

        assertEquals(5,
                items(result, "coverageWarnings").size());

        assertEquals(5,
                section(result, "summary")
                        .get("coverageWarningCount"));
    }

    @Test
    void reportsAiCandidateOmissions() {

        var findings = IntStream.rangeClosed(1, 40)
                .mapToObj(i -> finding(i, "HIGH"))
                .toList();

        aiResult("COMPLETED", List.of("RISK-1"), 30, 0);

        var result = service.review(report(findings), true);

        var coverage = section(result, "coverage");

        assertEquals(40,
                coverage.get("availableEvidenceCount"));

        assertEquals(30,
                coverage.get("submittedEvidenceCount"));

        assertEquals(10,
                coverage.get("notSubmittedEvidenceCount"));

        assertEquals(true,
                coverage.get("candidateLimitReached"));
    }

    @Test
    void reportsCatalogOmissionsSeparately() {

        var findings = IntStream.rangeClosed(1, 120)
                .mapToObj(i -> finding(i, "HIGH"))
                .toList();

        var result = service.review(report(findings), false);

        var coverage = section(result, "coverage");

        assertEquals(120,
                coverage.get("availableEvidenceCount"));

        assertEquals(100,
                coverage.get("retainedEvidenceCount"));

        assertEquals(20,
                coverage.get("catalogOmittedEvidenceCount"));

        assertEquals(true,
                coverage.get("catalogTruncated"));

        assertEquals(false,
                coverage.get("candidateLimitReached"));
    }

    @Test
    void handlesEmptyEvidence() {

        var result = service.review(
                report(List.of()), false);

        assertTrue(items(result,
                "prioritizedEvidence").isEmpty());

        assertTrue(items(result,
                "highSeverityFindings").isEmpty());

        assertTrue(items(result,
                "coverageWarnings").isEmpty());

        verifyNoInteractions(ai);
    }

    @Test
    void doesNotProduceMergeSafetyDecision() {

        var result = service.review(
                report(List.of()), false);

        assertFalse(result.containsKey("safeToMerge"));
        assertFalse(result.containsKey("mergeApproved"));

        assertFalse(items(result,
                "limitations").isEmpty());
    }
}
