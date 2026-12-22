package com.tracemind.backend.history;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnalysisReportComparisonServiceTest {

    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID workspace = UUID.randomUUID();

    private AnalysisReportService history;
    private AnalysisReportComparisonService service;

    @BeforeEach
    void setUp() {
        history = mock(AnalysisReportService.class);
        service = new AnalysisReportComparisonService(
                history, mapper);
    }

    private AnalysisReport report(
            AnalysisType type,
            String repository,
            String version,
            Integer prNumber,
            Map<String, Object> payload) {

        return new AnalysisReport(
                workspace, type, repository,
                null, BASE, HEAD, prNumber,
                version, mapper.writeValueAsString(payload));
    }

    private Map<String, Object> finding(
            String file, String severity) {

        return Map.of(
                "file", file,
                "rule", "Unsafe operation",
                "severity", severity);
    }

    private Map<String, Object> risk(
            int score,
            List<Map<String, Object>> findings,
            String patchStatus,
            String aiStatus) {

        return Map.of(
                "riskScore", score,
                "riskLevel", score >= 75 ? "CRITICAL"
                        : score >= 50 ? "HIGH"
                        : score >= 20 ? "MODERATE" : "LOW",
                "findingCount", findings.size(),
                "findings", findings,
                "severityCounts", Map.of(
                        "high", 0, "medium", 0, "low", 0),
                "patchCoverage", Map.of(
                        "status", patchStatus),
                "aiAnalysis", Map.of(
                        "status", aiStatus),
                "dependencyImpact", Map.of(
                        "status", "AVAILABLE",
                        "graphCoverageComplete", true,
                        "changedFileCoverageComplete", true,
                        "advancedMetricsComplete", true));
    }

    private Map<String, Object> pr(
            Map<String, Object> risk) {

        return Map.of(
                "changeRisk", risk,
                "coverage", Map.of(
                        "fileCoverageComplete", true));
    }

    private AnalysisReport prReport(
            Map<String, Object> risk) {

        return report(
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository", "1.0", 42, pr(risk));
    }

    private Map<String, Object> compare(
            AnalysisReport before,
            AnalysisReport after) {

        when(history.findScoped(workspace, ReportScope.PERSONAL, before.getId()))
                .thenReturn(Optional.of(before));

        when(history.findScoped(workspace, ReportScope.PERSONAL, after.getId()))
                .thenReturn(Optional.of(after));

        return service.compare(
                workspace, before.getId(), after.getId());
    }

    private Map<?, ?> section(
            Map<?, ?> result, String key) {

        return (Map<?, ?>) result.get(key);
    }

    @Test
    void comparesRiskScoreAndFindingCount() {

        var before = prReport(risk(
                30, List.of(finding("A.java", "HIGH")),
                "COMPLETE", "COMPLETED"));

        var after = prReport(risk(
                10, List.of(),
                "COMPLETE", "COMPLETED"));

        var result = compare(before, after);
        var metrics = section(result, "metrics");

        assertEquals(-20L,
                section(metrics, "riskScore").get("delta"));

        assertEquals("DECREASED",
                section(metrics, "riskScore").get("direction"));

        assertEquals(-1L,
                section(metrics, "findingCount").get("delta"));

        assertEquals("MODERATE",
                metrics.get("previousRiskLevel"));

        assertEquals("LOW",
                metrics.get("currentRiskLevel"));

        assertEquals(true, result.get("advisoryOnly"));
    }

    @Test
    void comparesFindingGroups() {

        var before = prReport(risk(20, List.of(
                finding("A.java", "HIGH"),
                finding("B.java", "LOW"),
                finding("C.java", "HIGH")),
                "COMPLETE", "COMPLETED"));

        var after = prReport(risk(20, List.of(
                finding("A.java", "HIGH"),
                finding("C.java", "MEDIUM"),
                finding("D.java", "LOW")),
                "COMPLETE", "COMPLETED"));

        var findings = section(
                compare(before, after), "findings");

        assertEquals(1, findings.get("newlyReportedGroupCount"));
        assertEquals(1, findings.get("noLongerReportedGroupCount"));
        assertEquals(1, findings.get("persistentGroupCount"));
        assertEquals(1,
                findings.get("distributionChangedGroupCount"));
    }

    @Test
    void preservesRepeatedFindingOccurrences() {

        var before = prReport(risk(10, List.of(
                finding("A.java", "HIGH")),
                "COMPLETE", "COMPLETED"));

        var after = prReport(risk(20, List.of(
                finding("A.java", "HIGH"),
                finding("A.java", "HIGH")),
                "COMPLETE", "COMPLETED"));

        var findings = section(
                compare(before, after), "findings");

        assertEquals(1,
                findings.get("distributionChangedGroupCount"));

        var groups = (List<?>) findings.get("groups");
        var group = (Map<?, ?>) groups.getFirst();

        assertEquals(1, group.get("previousCount"));
        assertEquals(2, group.get("currentCount"));
    }

    @Test
    void reportsCompleteCoverageWithoutClaimingImprovement() {

        var before = prReport(risk(
                20, List.of(), "COMPLETE", "COMPLETED"));

        var after = prReport(risk(
                10, List.of(), "COMPLETE", "COMPLETED"));

        var coverage = section(
                compare(before, after), "coverage");

        assertEquals("COMPARABLE", coverage.get("status"));
        assertEquals(false,
                coverage.get("qualityImprovementVerified"));
        assertEquals(false,
                coverage.get("identicalConfigurationVerified"));
    }

    @Test
    void reportsLimitedPatchCoverage() {

        var before = prReport(risk(
                20, List.of(), "COMPLETE", "COMPLETED"));

        var after = prReport(risk(
                10, List.of(), "PARTIAL", "COMPLETED"));

        assertEquals("LIMITED",
                section(compare(before, after),
                        "coverage").get("status"));
    }

    @Test
    void reportsDisabledAiAsLimited() {

        var before = prReport(risk(
                20, List.of(), "COMPLETE", "COMPLETED"));

        var after = prReport(risk(
                10, List.of(), "COMPLETE", "DISABLED"));

        assertEquals("LIMITED",
                section(compare(before, after),
                        "coverage").get("status"));
    }

    @Test
    void doesNotTreatMissingMetricsAsZero() {

        var before = prReport(risk(
                20, List.of(), "COMPLETE", "COMPLETED"));

        var after = prReport(Map.of());

        var result = compare(before, after);
        var score = section(
                section(result, "metrics"), "riskScore");

        assertEquals("UNAVAILABLE", score.get("status"));
        assertNull(score.get("delta"));
        assertEquals("UNVERIFIED",
                section(result, "coverage").get("status"));
    }

    @Test
    void rejectsInvalidRiskScore() {

        var before = prReport(risk(
                20, List.of(), "COMPLETE", "COMPLETED"));

        var after = prReport(risk(
                101, List.of(), "COMPLETE", "COMPLETED"));

        var metrics = section(
                compare(before, after), "metrics");

        assertEquals("UNAVAILABLE",
                section(metrics, "riskScore").get("status"));

        assertEquals("UNKNOWN",
                metrics.get("currentRiskLevel"));
    }

    @Test
    void rejectsMalformedFindingInventoryEntries() {

        var before = prReport(risk(
                10, List.of(), "COMPLETE", "COMPLETED"));

        var after = prReport(risk(
                10, List.of(finding("A.java", "INVALID")),
                "COMPLETE", "COMPLETED"));

        var findings = section(
                compare(before, after), "findings");

        assertEquals("PARTIAL", findings.get("status"));
        assertEquals(1, findings.get("currentRejectedCount"));
    }

    @Test
    void repositoryReportsDoNotInventCompleteFindingInventory() {

        var before = report(
                AnalysisType.REPOSITORY_INTELLIGENCE,
                "owner/repository", "1.0", null,
                Map.of("repositoryHealth", Map.of(
                        "riskScore", 20,
                        "riskLevel", "MODERATE")));

        var after = report(
                AnalysisType.REPOSITORY_INTELLIGENCE,
                "owner/repository", "1.0", null,
                Map.of("repositoryHealth", Map.of(
                        "riskScore", 10,
                        "riskLevel", "LOW")));

        var result = compare(before, after);

        assertEquals("UNAVAILABLE",
                section(result, "findings").get("status"));

        assertEquals(-10L,
                section(section(result, "metrics"),
                        "riskScore").get("delta"));
    }

    @Test
    void standaloneChangeRiskCoverageRemainsUnverified() {

        var before = report(
                AnalysisType.CHANGE_RISK,
                "owner/repository", "1.0", null,
                risk(20, List.of(), "COMPLETE", "COMPLETED"));

        var after = report(
                AnalysisType.CHANGE_RISK,
                "owner/repository", "1.0", null,
                risk(10, List.of(), "COMPLETE", "COMPLETED"));

        assertEquals("UNVERIFIED",
                section(compare(before, after),
                        "coverage").get("status"));
    }

    @Test
    void rejectsDifferentRepositories() {

        var before = prReport(Map.of());

        var after = report(
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "other/repository", "1.0", 42, Map.of());

        assertThrows(IllegalArgumentException.class,
                () -> compare(before, after));
    }

    @Test
    void rejectsDifferentAnalysisTypes() {

        var before = prReport(Map.of());

        var after = report(
                AnalysisType.CHANGE_RISK,
                "owner/repository", "1.0", null, Map.of());

        assertThrows(IllegalArgumentException.class,
                () -> compare(before, after));
    }

    @Test
    void rejectsDifferentVersions() {

        var before = prReport(Map.of());

        var after = report(
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository", "2.0", 42, Map.of());

        assertThrows(IllegalArgumentException.class,
                () -> compare(before, after));
    }

    @Test
    void rejectsDifferentPullRequests() {

        var before = prReport(Map.of());

        var after = report(
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository", "1.0", 43, Map.of());

        assertThrows(IllegalArgumentException.class,
                () -> compare(before, after));
    }

    @Test
    void rejectsSameReport() {

        UUID id = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> service.compare(workspace, id, id));

        verifyNoInteractions(history);
    }

    @Test
    void rejectsReportOutsideWorkspace() {

        UUID previous = UUID.randomUUID();
        UUID current = UUID.randomUUID();

        when(history.findScoped(workspace, ReportScope.PERSONAL, previous))
                .thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class,
                () -> service.compare(
                        workspace, previous, current));

        verify(history).findScoped(workspace, ReportScope.PERSONAL, previous);
        verifyNoMoreInteractions(history);
    }

    @Test
    void rejectsMalformedStoredJson() {

        var before = new AnalysisReport(
                workspace,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository", null, BASE, HEAD,
                42, "1.0", "{invalid-json");

        var after = prReport(Map.of());

        assertThrows(IllegalStateException.class,
                () -> compare(before, after));
    }
}
