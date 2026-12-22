package com.tracemind.backend.history;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PullRequestMarkdownReportServiceTest {

    private final PullRequestMarkdownReportService service =
            new PullRequestMarkdownReportService();

    static Map<String, Object> report() {

        Map<String, Object> report = new LinkedHashMap<>();

        report.put("repository", "owner/repository");
        report.put("analysisType", "PULL_REQUEST_INTELLIGENCE");
        report.put("reportVersion", "1.0");

        report.put("pullRequest", Map.of(
                "number", 42,
                "title", "Improve authentication",
                "state", "open",
                "baseSha", "a".repeat(40),
                "headSha", "b".repeat(40)));

        report.put("changeRisk", Map.of(
                "riskScore", 10,
                "riskLevel", "LOW",
                "findingCount", 1,
                "findings", List.of(Map.of(
                        "severity", "HIGH",
                        "rule", "Sensitive Data Exposure",
                        "file", "AuthService.java")),
                "dependencyImpact", Map.of(
                        "status", "AVAILABLE",
                        "uniqueAffectedFileCount", 1,
                        "affectedFiles", List.of("Client.java"),
                        "graphCoverageComplete", false)));

        report.put("testImpact", Map.of(
                "status", "PARTIAL",
                "recommendedTestCount", 1,
                "recommendedTests", List.of(Map.of(
                        "file", "AuthServiceTest.java",
                        "priority", 1,
                        "reasons", List.of("CHANGED_TEST"),
                        "relatedChangedFiles",
                        List.of("AuthService.java")))));

        report.put("review", Map.of(
                "analysisMode", "DETERMINISTIC",
                "prioritizedEvidence", List.of(),
                "limitations", List.of("Advisory review")));

        report.put("mergeReadiness", Map.of(
                "status", "BLOCKED",
                "blockers", List.of(Map.of(
                        "code", "CI_FAILED",
                        "message", "Reported checks failed")),
                "reviewItems", List.of(),
                "evidenceGaps", List.of(Map.of(
                        "code", "DEPENDENCY_COVERAGE_INCOMPLETE",
                        "message", "Dependency evidence incomplete")),
                "requiredChecksVerified", false,
                "branchProtectionVerified", false,
                "approvalsVerified", false));

        report.put("ciChecks", Map.of(
                "status", "FAILED",
                "headSha", "b".repeat(40)));

        report.put("coverage", Map.of(
                "reportedChangedFileCount", 2,
                "retrievedChangedFileCount", 2,
                "fileCoverageComplete", true,
                "patchCoverage", Map.of("status", "COMPLETE")));

        report.put("limitations",
                List.of("Static analysis only"));

        return report;
    }

    @Test
    void exportsReportIdentityAndAdvisoryNotice() {

        String markdown = service.generate(report());

        assertTrue(markdown.startsWith(
                "# TraceMind — Pull Request Review"));

        assertTrue(markdown.contains(
                "Authenticity has not been verified"));

        assertTrue(markdown.contains(
                "Not authorization to merge"));

        assertTrue(markdown.contains("owner&#47;repository"));
        assertTrue(markdown.contains("a".repeat(40)));
        assertTrue(markdown.contains("b".repeat(40)));
    }

    @Test
    void exportsRiskAndDependencyEvidence() {

        String markdown = service.generate(report());

        assertTrue(markdown.contains("Sensitive Data Exposure"));
        assertTrue(markdown.contains("AuthService&#46;java"));
        assertTrue(markdown.contains("Client&#46;java"));
        assertTrue(markdown.contains("## Dependency Impact"));
    }

    @Test
    void exportsActualRecommendedTestsContract() {

        String markdown = service.generate(report());

        assertTrue(markdown.contains(
                "AuthServiceTest&#46;java"));

        assertTrue(markdown.contains("CHANGED&#95;TEST"));
        assertTrue(markdown.contains("relatedChangedFiles"));
    }

    @Test
    void preservesBlockersAndEvidenceGaps() {

        String markdown = service.generate(report());

        assertTrue(markdown.contains("BLOCKED"));
        assertTrue(markdown.contains("CI&#95;FAILED"));
        assertTrue(markdown.contains(
                "Dependency evidence incomplete"));

        assertTrue(markdown.contains(
                "**Branch protection verified:** false"));
    }

    @Test
    void distinguishesMissingEvidenceFromEmptyEvidence() {

        var input = report();

        input.remove("testImpact");

        String markdown = service.generate(input);

        assertTrue(markdown.contains("Evidence unavailable."));
        assertTrue(markdown.contains("No entries reported."));
    }

    @Test
    void rejectsUnsupportedReportType() {

        var input = report();
        input.put("analysisType", "CHANGE_RISK");

        assertThrows(IllegalArgumentException.class,
                () -> service.generate(input));
    }

    @Test
    void rejectsUnsupportedVersion() {

        var input = report();
        input.put("reportVersion", "99.0");

        assertThrows(IllegalArgumentException.class,
                () -> service.generate(input));
    }

    @Test
    void rejectsNullReport() {

        assertThrows(IllegalArgumentException.class,
                () -> service.generate(null));
    }

    @Test
    void encodesUntrustedMarkdownAndHtml() {

        var input = report();

        input.put("pullRequest", Map.of(
                "title",
                "<script>alert(1)</script>\n"
                + "# Injected heading\n"
                + "![image](https://example.com)\n"
                + "@everyone"));

        String markdown = service.generate(input);

        assertFalse(markdown.contains("<script>"));
        assertFalse(markdown.contains("\n# Injected heading"));
        assertFalse(markdown.contains("![image]"));
        assertFalse(markdown.contains("@everyone"));
        assertTrue(markdown.contains("&#60;script&#62;"));
    }

    @Test
    void removesControlAndBidiCharacters() {

        var input = report();

        input.put("pullRequest", Map.of(
                "title", "safe\u202Etext\u0000end"));

        String markdown = service.generate(input);

        assertFalse(markdown.contains("\u202E"));
        assertFalse(markdown.contains("\u0000"));
    }

    @Test
    void disclosesOmittedEvidence() {

        var input = report();

        List<String> limitations = new ArrayList<>();

        for (int i = 0; i < 60; i++) {
            limitations.add("Limitation " + i);
        }

        input.put("limitations", limitations);

        String markdown = service.generate(input);

        assertTrue(markdown.contains(
                "10 additional entries omitted"));

        assertFalse(markdown.contains("Limitation 59"));
    }

    @Test
    void rejectsOversizedOutput() {

        var input = report();

        List<Map<String, Object>> findings = new ArrayList<>();

        for (int i = 0; i < 50; i++) {
            findings.add(Map.of(
                    "explanation", "!".repeat(2000),
                    "recommendation", "!".repeat(2000)));
        }

        input.put("changeRisk", Map.of("findings", findings));

        assertThrows(IllegalArgumentException.class,
                () -> service.generate(input));
    }

    @Test
    void producesDeterministicOutput() {

        assertEquals(
                service.generate(report()),
                service.generate(report()));
    }
}
