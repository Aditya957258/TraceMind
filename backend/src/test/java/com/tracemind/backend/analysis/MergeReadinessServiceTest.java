package com.tracemind.backend.analysis;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MergeReadinessServiceTest {

    private static final String SHA = "a".repeat(40);

    private final MergeReadinessService service =
            new MergeReadinessService();

    private Map<String, Object> report() {

        Map<String, Object> pr = new LinkedHashMap<>();

        pr.put("state", "open");
        pr.put("draft", false);
        pr.put("draftStatusKnown", true);
        pr.put("merged", false);
        pr.put("mergeable", true);
        pr.put("mergeableState", "clean");
        pr.put("headSha", SHA);

        Map<String, Object> coverage = new LinkedHashMap<>();

        coverage.put("fileCoverageComplete", true);
        coverage.put("patchCoverage",
                Map.of("status", "COMPLETE"));

        Map<String, Object> risk = new LinkedHashMap<>();

        risk.put("riskLevel", "LOW");
        risk.put("findings", List.of());
        risk.put("aiAnalysis",
                Map.of("status", "COMPLETED"));

        risk.put("dependencyImpact", Map.of(
                "status", "AVAILABLE",
                "graphCoverageComplete", true,
                "changedFileCoverageComplete", true));

        Map<String, Object> report = new LinkedHashMap<>();

        report.put("pullRequest", pr);
        report.put("coverage", coverage);
        report.put("changeRisk", risk);
        report.put("testImpact",
                Map.of("status", "AVAILABLE"));

        return report;
    }

    private Map<String, Object> checks(String status) {

        return new LinkedHashMap<>(Map.of(
                "headSha", SHA,
                "status", status,
                "coverageComplete", true));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> section(
            Map<String, Object> report, String key) {

        return (Map<String, Object>) report.get(key);
    }

    private void assertStatus(
            String expected,
            Map<String, Object> report,
            Map<String, Object> checks) {

        var result = service.assess(report, checks);

        assertEquals(expected, result.get("status"));
        assertEquals(true, result.get("advisoryOnly"));
        assertEquals("DETERMINISTIC",
                result.get("assessmentMode"));
    }

    private boolean containsCode(
            Map<String, Object> result,
            String section,
            String code) {

        return ((List<?>) result.get(section)).stream()
                .anyMatch(item ->
                        item instanceof Map<?, ?> map
                        && code.equals(map.get("code")));
    }

    @Test
    void completeEvidenceIsReadyForHumanReview() {
        assertStatus("READY_FOR_REVIEW",
                report(), checks("PASSED"));
    }

    @Test
    void closedPullRequestIsBlocked() {
        var r = report();
        section(r, "pullRequest").put("state", "closed");

        assertStatus("BLOCKED", r, checks("PASSED"));
    }

    @Test
    void mergedPullRequestIsBlocked() {
        var r = report();
        section(r, "pullRequest").put("merged", true);

        assertStatus("BLOCKED", r, checks("PASSED"));
    }

    @Test
    void draftPullRequestIsBlocked() {
        var r = report();
        section(r, "pullRequest").put("draft", true);

        assertStatus("BLOCKED", r, checks("PASSED"));
    }

    @Test
    void mergeConflictIsBlocked() {
        var r = report();
        section(r, "pullRequest").put("mergeable", false);

        assertStatus("BLOCKED", r, checks("PASSED"));
    }

    @Test
    void githubBlockedStateIsBlocking() {
        var r = report();
        section(r, "pullRequest")
                .put("mergeableState", "blocked");

        assertStatus("BLOCKED", r, checks("PASSED"));
    }

    @Test
    void unknownMergeabilityIsNotReady() {
        var r = report();
        section(r, "pullRequest").put("mergeable", null);

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void missingDraftStatusIsNotReady() {
        var r = report();
        section(r, "pullRequest")
                .put("draftStatusKnown", false);

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void failedChecksAreBlocking() {
        assertStatus("BLOCKED",
                report(), checks("FAILED"));
    }

    @Test
    void pendingChecksRequireReview() {
        assertStatus("REVIEW_REQUIRED",
                report(), checks("PENDING"));
    }

    @Test
    void missingChecksAreNotPassing() {
        assertStatus("INSUFFICIENT_EVIDENCE",
                report(), checks("NO_CHECKS"));
    }

    @Test
    void unavailableChecksAreNotPassing() {
        assertStatus("INSUFFICIENT_EVIDENCE",
                report(), checks("UNAVAILABLE"));
    }

    @Test
    void incompleteChecksAreNotPassing() {
        var c = checks("PASSED");
        c.put("coverageComplete", false);

        assertStatus("INSUFFICIENT_EVIDENCE", report(), c);
    }

    @Test
    void staleChecksCannotEstablishReadiness() {
        var c = checks("PASSED");
        c.put("headSha", "b".repeat(40));

        var result = service.assess(report(), c);

        assertEquals("INSUFFICIENT_EVIDENCE",
                result.get("status"));

        assertEquals(false, result.get("ciHeadVerified"));

        assertTrue(containsCode(
                result, "evidenceGaps", "CHECK_HEAD_MISMATCH"));
    }

    @Test
    void criticalFindingsAreBlocking() {
        var r = report();

        section(r, "changeRisk").put("findings",
                List.of(Map.of("severity", "CRITICAL")));

        var result = service.assess(r, checks("PASSED"));

        assertEquals("BLOCKED", result.get("status"));
        assertEquals(1, result.get("criticalFindingCount"));
    }

    @Test
    void highFindingsRequireReview() {
        var r = report();

        section(r, "changeRisk").put("findings",
                List.of(Map.of("severity", "HIGH")));

        assertStatus("REVIEW_REQUIRED", r, checks("PASSED"));
    }

    @Test
    void mediumFindingsRequireReview() {
        var r = report();

        section(r, "changeRisk").put("findings",
                List.of(Map.of("severity", "MEDIUM")));

        assertStatus("REVIEW_REQUIRED", r, checks("PASSED"));
    }

    @Test
    void incompleteDependencyCoverageIsNotReady() {
        var r = report();

        section(r, "changeRisk").put(
                "dependencyImpact",
                Map.of("status", "UNAVAILABLE"));

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void incompletePatchCoverageIsNotReady() {
        var r = report();

        section(r, "coverage").put(
                "patchCoverage",
                Map.of("status", "PARTIAL"));

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void incompleteTestImpactIsNotReady() {
        var r = report();
        r.put("testImpact", Map.of("status", "PARTIAL"));

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void failedAiRiskAnalysisIsNotReady() {
        var r = report();

        section(r, "changeRisk").put(
                "aiAnalysis", Map.of("status", "FAILED"));

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void blockersTakePrecedenceWithoutHidingEvidenceGaps() {
        var r = report();

        section(r, "pullRequest").put("draft", true);
        section(r, "coverage")
                .put("fileCoverageComplete", false);

        var result = service.assess(r, checks("PENDING"));

        assertEquals("BLOCKED", result.get("status"));
        assertFalse((Boolean) result.get("evidenceComplete"));

        assertTrue(containsCode(
                result, "blockers", "DRAFT_PR"));

        assertTrue(containsCode(
                result, "reviewItems", "CI_PENDING"));

        assertTrue(containsCode(
                result, "evidenceGaps",
                "FILE_COVERAGE_INCOMPLETE"));
    }

    @Test
    void malformedFindingsAreNotTreatedAsSafe() {
        var r = report();

        section(r, "changeRisk").put("findings",
                List.of(Map.of("severity", "UNKNOWN")));

        assertStatus("INSUFFICIENT_EVIDENCE",
                r, checks("PASSED"));
    }

    @Test
    void missingReportEvidenceIsNotReady() {
        assertStatus("INSUFFICIENT_EVIDENCE",
                Map.of(), Map.of());
    }

    @Test
    void neverClaimsMergeAuthorization() {
        var result = service.assess(
                report(), checks("PASSED"));

        assertEquals(true, result.get("advisoryOnly"));
        assertEquals(false, result.get("requiredChecksVerified"));
        assertEquals(false, result.get("branchProtectionVerified"));
        assertEquals(false, result.get("approvalsVerified"));

        assertFalse(result.containsKey("safeToMerge"));
        assertFalse(result.containsKey("mergeApproved"));
    }

    @Test
    void failedChecksPreserveIncompleteCoverageGap() {
        var c = checks("FAILED");
        c.put("coverageComplete", false);

        var result = service.assess(report(), c);

        assertEquals("BLOCKED", result.get("status"));
        assertEquals(false, result.get("evidenceComplete"));

        assertTrue(containsCode(
                result, "blockers", "CI_FAILED"));

        assertTrue(containsCode(
                result, "evidenceGaps",
                "CI_EVIDENCE_INCOMPLETE"));
    }

    @Test
    void pendingChecksPreserveIncompleteCoverageGap() {
        var c = checks("PENDING");
        c.put("coverageComplete", false);

        var result = service.assess(report(), c);

        assertEquals("REVIEW_REQUIRED", result.get("status"));
        assertEquals(false, result.get("evidenceComplete"));

        assertTrue(containsCode(
                result, "reviewItems", "CI_PENDING"));

        assertTrue(containsCode(
                result, "evidenceGaps",
                "CI_EVIDENCE_INCOMPLETE"));
    }

    @Test
    void malformedDraftMetadataCannotEstablishReadiness() {
        var r = report();

        section(r, "pullRequest").put("draft", "false");

        var result = service.assess(r, checks("PASSED"));

        assertEquals("INSUFFICIENT_EVIDENCE",
                result.get("status"));

        assertTrue(containsCode(
                result, "evidenceGaps",
                "DRAFT_STATUS_UNKNOWN"));
    }

    @Test
    void absentDraftMetadataCannotEstablishReadiness() {
        var r = report();

        section(r, "pullRequest").remove("draft");

        var result = service.assess(r, checks("PASSED"));

        assertEquals("INSUFFICIENT_EVIDENCE",
                result.get("status"));

        assertTrue(containsCode(
                result, "evidenceGaps",
                "DRAFT_STATUS_UNKNOWN"));
    }

    @Test
    void missingCiCoverageFlagCannotHideEvidenceGap() {
        var c = checks("FAILED");
        c.remove("coverageComplete");

        var result = service.assess(report(), c);

        assertEquals("BLOCKED", result.get("status"));
        assertEquals(false, result.get("evidenceComplete"));

        assertTrue(containsCode(
                result, "evidenceGaps",
                "CI_EVIDENCE_INCOMPLETE"));
    }

}
