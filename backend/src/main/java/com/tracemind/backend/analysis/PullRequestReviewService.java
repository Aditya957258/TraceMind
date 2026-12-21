package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class PullRequestReviewService {

    private static final int MAX_PRIORITIES = 8;

    private final PullRequestReviewEvidenceCatalog catalog;
    private final AiPullRequestReviewerService aiReviewer;

    public PullRequestReviewService(
            PullRequestReviewEvidenceCatalog catalog,
            AiPullRequestReviewerService aiReviewer) {

        this.catalog = catalog;
        this.aiReviewer = aiReviewer;
    }

    public Map<String, Object> review(
            Map<String, Object> report,
            boolean includeAi) {

        var detailed = catalog.buildDetailed(report);
        var evidence = detailed.evidence();

        Map<String, Map<String, Object>> byId =
                new LinkedHashMap<>();

        for (var item : evidence) {
            byId.put((String) item.get("evidenceId"), item);
        }

        var ai = includeAi
                ? aiReviewer.analyze(evidence)
                : new AiPullRequestReviewerService.AnalysisResult(
                        "NOT_REQUESTED", List.of(), 0, 0);

        Map<String, Map<String, Object>> priorities =
                new LinkedHashMap<>();

        int acceptedAiSelections = 0;

        // Resolve only existing, validated catalog evidence.
        for (String id : ai.prioritizedEvidenceIds()) {

            if (priorities.size() >= MAX_PRIORITIES) {
                break;
            }

            if (byId.containsKey(id)
                    && !priorities.containsKey(id)) {

                priorities.put(id, byId.get(id));
                acceptedAiSelections++;
            }
        }

        // Fill remaining slots deterministically.
        for (var item : evidence) {

            if (priorities.size() >= MAX_PRIORITIES) {
                break;
            }

            priorities.putIfAbsent(
                    (String) item.get("evidenceId"), item);
        }

        List<Map<String, Object>> highSeverityFindings =
                evidence.stream()
                        .filter(item -> "RISK_FINDING".equals(
                                item.get("category")))
                        .filter(item ->
                                "CRITICAL".equals(
                                        item.get("severity"))
                                || "HIGH".equals(
                                        item.get("severity")))
                        .toList();

        List<Map<String, Object>> coverageWarnings =
                evidence.stream()
                        .filter(item ->
                                "COVERAGE_LIMITATION".equals(
                                        item.get("category")))
                        .toList();

        List<String> limitations = new ArrayList<>();

        limitations.add(
                "Review priorities are advisory and do not "
                + "establish merge safety.");

        if (detailed.truncated()) {
            limitations.add(
                    "Evidence catalog limits excluded some "
                    + "entries. Inspect the original analysis.");
        }

        if (includeAi
                && ai.submittedEvidenceCount() > 0
                && ai.submittedEvidenceCount() < evidence.size()) {

            limitations.add(
                    "AI prioritization considered only a "
                    + "subset of retained evidence.");
        }

        if (includeAi && acceptedAiSelections == 0) {
            limitations.add(
                    "No AI priorities were accepted. "
                    + "Deterministic review priorities are used.");
        }

        Map<String, Object> coverage =
                new LinkedHashMap<>();

        coverage.put("availableEvidenceCount",
                detailed.availableEvidenceCount());

        coverage.put("retainedEvidenceCount",
                evidence.size());

        coverage.put("catalogTruncated",
                detailed.truncated());

        coverage.put("catalogOmittedEvidenceCount",
                detailed.omittedEvidenceCount());

        coverage.put("omittedRiskCount",
                detailed.omittedRiskCount());

        coverage.put("omittedImpactCount",
                detailed.omittedImpactCount());

        coverage.put("omittedTestCount",
                detailed.omittedTestCount());

        coverage.put("submittedEvidenceCount",
                ai.submittedEvidenceCount());

        coverage.put("notSubmittedEvidenceCount",
                evidence.size() - ai.submittedEvidenceCount());

        coverage.put("candidateLimitReached",
                ai.submittedEvidenceCount() > 0
                && ai.submittedEvidenceCount() < evidence.size());

        Map<String, Object> summary =
                new LinkedHashMap<>();

        summary.put("retainedRiskFindingCount",
                count(evidence, "RISK_FINDING"));

        summary.put("retainedHighSeverityFindingCount",
                highSeverityFindings.size());

        summary.put("dependencyImpactItemCount",
                count(evidence, "DEPENDENCY_IMPACT"));

        summary.put("recommendedTestItemCount",
                count(evidence, "TEST_RECOMMENDATION"));

        summary.put("coverageWarningCount",
                coverageWarnings.size());

        Map<String, Object> result =
                new LinkedHashMap<>();

        result.put("analysisMode",
                acceptedAiSelections > 0
                        ? "AI_ASSISTED"
                        : "DETERMINISTIC");

        result.put("aiAnalysis", Map.of(
                "status", ai.status(),
                "acceptedSelectionCount", acceptedAiSelections,
                "rejectedSelectionCount", ai.rejectedCount()
        ));

        result.put("summary", summary);
        result.put("coverage", coverage);

        result.put("prioritizedEvidence",
                List.copyOf(priorities.values()));

        result.put("highSeverityFindings",
                highSeverityFindings);

        result.put("coverageWarnings",
                coverageWarnings);

        result.put("limitations",
                List.copyOf(limitations));

        return result;
    }

    private long count(
            List<Map<String, Object>> evidence,
            String category) {

        return evidence.stream()
                .filter(item ->
                        category.equals(item.get("category")))
                .count();
    }
}
