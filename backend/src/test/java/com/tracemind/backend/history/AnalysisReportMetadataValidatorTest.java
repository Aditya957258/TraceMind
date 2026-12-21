package com.tracemind.backend.history;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnalysisReportMetadataValidatorTest {

    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);

    private Map<String, Object> prReport() {
        return new HashMap<>(Map.of(
                "repository", "Owner/Repository",
                "reportVersion", "1.0",
                "analysisType", "PULL_REQUEST_INTELLIGENCE",
                "pullRequest", Map.of(
                        "number", 42,
                        "baseSha", BASE,
                        "headSha", HEAD)));
    }

    private void validatePr(Map<String, Object> report) {
        AnalysisReportMetadataValidator.validate(
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository",
                null, BASE, HEAD, 42, "1.0", report);
    }

    @Test
    void acceptsMatchingPullRequestMetadata() {
        assertDoesNotThrow(() -> validatePr(prReport()));
    }

    @Test
    void rejectsRepositoryMismatch() {
        var report = prReport();
        report.put("repository", "other/repository");

        assertThrows(IllegalArgumentException.class,
                () -> validatePr(report));
    }

    @Test
    void rejectsVersionMismatch() {
        var report = prReport();
        report.put("reportVersion", "2.0");

        assertThrows(IllegalArgumentException.class,
                () -> validatePr(report));
    }

    @Test
    void rejectsAnalysisTypeMismatch() {
        var report = prReport();
        report.put("analysisType", "CHANGE_RISK");

        assertThrows(IllegalArgumentException.class,
                () -> validatePr(report));
    }

    @Test
    void rejectsPullRequestNumberMismatch() {
        var report = prReport();
        report.put("pullRequest", Map.of(
                "number", 43,
                "baseSha", BASE,
                "headSha", HEAD));

        assertThrows(IllegalArgumentException.class,
                () -> validatePr(report));
    }

    @Test
    void rejectsHeadShaMismatch() {
        var report = prReport();
        report.put("pullRequest", Map.of(
                "number", 42,
                "baseSha", BASE,
                "headSha", "c".repeat(40)));

        assertThrows(IllegalArgumentException.class,
                () -> validatePr(report));
    }

    @Test
    void rejectsMissingPullRequestMetadata() {
        var report = prReport();
        report.remove("pullRequest");

        assertThrows(IllegalArgumentException.class,
                () -> validatePr(report));
    }

    private Map<String, Object> repositoryReport() {
        return Map.of(
                "repository", "owner/repository",
                "reportVersion", "1.0",
                "analyzedRef", "main",
                "treeSha", HEAD);
    }

    @Test
    void acceptsRepositoryTreeMetadata() {
        assertDoesNotThrow(() ->
                AnalysisReportMetadataValidator.validate(
                        AnalysisType.REPOSITORY_INTELLIGENCE,
                        "owner/repository",
                        "main", null, null, null,
                        "1.0", repositoryReport()));
    }

    @Test
    void rejectsTreeShaAsCommitSha() {
        assertThrows(IllegalArgumentException.class, () ->
                AnalysisReportMetadataValidator.validate(
                        AnalysisType.REPOSITORY_INTELLIGENCE,
                        "owner/repository",
                        "main", null, HEAD, null,
                        "1.0", repositoryReport()));
    }

    @Test
    void rejectsRepositoryReferenceMismatch() {
        assertThrows(IllegalArgumentException.class, () ->
                AnalysisReportMetadataValidator.validate(
                        AnalysisType.REPOSITORY_INTELLIGENCE,
                        "owner/repository",
                        "develop", null, null, null,
                        "1.0", repositoryReport()));
    }

    @Test
    void acceptsMatchingChangeRiskRevisions() {
        assertDoesNotThrow(() ->
                AnalysisReportMetadataValidator.validate(
                        AnalysisType.CHANGE_RISK,
                        "owner/repository",
                        null, BASE, HEAD, null, "1.0",
                        Map.of(
                                "repository", "owner/repository",
                                "base", BASE,
                                "head", HEAD)));
    }

    @Test
    void rejectsUnresolvedChangeRiskReferences() {
        assertThrows(IllegalArgumentException.class, () ->
                AnalysisReportMetadataValidator.validate(
                        AnalysisType.CHANGE_RISK,
                        "owner/repository",
                        null, BASE, HEAD, null, "1.0",
                        Map.of(
                                "repository", "owner/repository",
                                "base", "main",
                                "head", "develop")));
    }
}
