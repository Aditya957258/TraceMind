package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

@Service
public class PullRequestReviewEvidenceCatalog {

    private static final int MAX_RISK_ITEMS = 100;
    private static final int MAX_IMPACT_ITEMS = 100;
    private static final int MAX_TEST_ITEMS = 100;

    private static final Set<String> SEVERITIES = Set.of(
            "CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO");

    public record CatalogResult(
            List<Map<String, Object>> evidence,
            int omittedRiskCount,
            int omittedImpactCount,
            int omittedTestCount) {

        public int omittedEvidenceCount() {
            return omittedRiskCount
                    + omittedImpactCount
                    + omittedTestCount;
        }

        public boolean truncated() {
            return omittedEvidenceCount() > 0;
        }

        public int availableEvidenceCount() {
            return evidence.size() + omittedEvidenceCount();
        }
    }

    public List<Map<String, Object>> build(
            Map<String, Object> report) {

        return buildDetailed(report).evidence();
    }

    public CatalogResult buildDetailed(
            Map<String, Object> report) {

        if (report == null) {
            return new CatalogResult(List.of(), 0, 0, 0);
        }

        Map<?, ?> risk = map(report.get("changeRisk"));
        Map<?, ?> coverage = map(report.get("coverage"));
        Map<?, ?> impact = map(risk.get("dependencyImpact"));
        Map<?, ?> tests = map(report.get("testImpact"));

        List<Map<String, Object>> result = new ArrayList<>();

        int omittedRisk = addRiskEvidence(result, risk);
        int omittedImpact = addImpactEvidence(result, impact);
        int omittedTests = addTestEvidence(result, tests);
        addCoverageEvidence(
                result, coverage, risk, impact, tests);

        result.sort(
                Comparator
                    .comparingInt(
                        (Map<String, Object> item) ->
                            rank(item))
                    .thenComparing(
                        Comparator.comparingInt(
                            (Map<String, Object> item) ->
                                number(item.get(
                                    "affectedFileCount"))
                        ).reversed()
                    )
                    .thenComparingInt(item ->
                        number(item.get("testPriority")))
                    .thenComparing(item ->
                        String.valueOf(item.get("evidenceId")))
        );

        return new CatalogResult(
                List.copyOf(result),
                omittedRisk,
                omittedImpact,
                omittedTests
        );
    }

    private int addRiskEvidence(
            List<Map<String, Object>> result,
            Map<?, ?> risk) {

        List<Map<?, ?>> findings =
                new ArrayList<>(entries(risk.get("findings")));

        findings.sort(
                Comparator.comparingInt(item ->
                        severityRank(item.get("severity"))));

        int count = 0;
        int omitted = 0;

        for (Map<?, ?> finding : findings) {

            if (!(finding.get("file") instanceof String file)
                    || file.isBlank()
                    || !(finding.get("severity")
                            instanceof String severity)
                    || !SEVERITIES.contains(severity)
                    || !(finding.get("rule") instanceof String rule)
                    || rule.isBlank()) {

                continue;
            }

            if (count >= MAX_RISK_ITEMS) {
                omitted++;
                continue;
            }

            Map<String, Object> item = evidence(
                    "RISK-" + (++count),
                    "RISK_FINDING",
                    severity,
                    "Review reported change-risk finding"
            );

            item.put("file", file);
            item.put("rule", rule);

            copyString(finding, item, "explanation");
            copyString(finding, item, "recommendation");
            copyString(finding, item, "source");

            if (finding.get("line") instanceof Integer line
                    && line > 0) {
                item.put("line", line);
            }

            if ("AI".equals(finding.get("source"))) {

                copyString(finding, item, "category",
                        "riskCategory");

                if (finding.get("confidence")
                        instanceof Number confidence) {

                    double value = confidence.doubleValue();

                    if (Double.isFinite(value)
                            && value >= 0.0
                            && value <= 1.0) {
                        item.put("confidence", value);
                    }
                }

                if (finding.get("evidence")
                        instanceof Map<?, ?> rawEvidence
                        && rawEvidence.get("line")
                                instanceof Integer evidenceLine
                        && evidenceLine > 0
                        && Integer.valueOf(evidenceLine)
                                .equals(finding.get("line"))) {

                    item.put("evidence",
                            Map.of("line", evidenceLine));
                }
            }

            result.add(item);
        }

        return omitted;
    }

    private int addImpactEvidence(
            List<Map<String, Object>> result,
            Map<?, ?> impact) {

        if (!"AVAILABLE".equals(impact.get("status"))) {
            return 0;
        }

        List<Map<?, ?>> files =
                new ArrayList<>(entries(impact.get("files")));

        files.sort(
                Comparator.comparingInt(
                        (Map<?, ?> item) ->
                            number(item.get("impactCount"))
                ).reversed()
        );

        int count = 0;
        int omitted = 0;

        for (Map<?, ?> fileImpact : files) {

            if (!(fileImpact.get("file") instanceof String file)
                    || file.isBlank()) {
                continue;
            }

            int affected =
                    number(fileImpact.get("impactCount"));

            boolean cycle = Boolean.TRUE.equals(
                    fileImpact.get("participatesInCycle"));

            if (affected == 0 && !cycle) {
                continue;
            }

            if (count >= MAX_IMPACT_ITEMS) {
                omitted++;
                continue;
            }

            Map<String, Object> item = evidence(
                    "IMPACT-" + (++count),
                    "DEPENDENCY_IMPACT",
                    "REVIEW",
                    "Inspect affected static dependencies"
            );

            item.put("file", file);
            item.put("affectedFileCount", affected);
            item.put("participatesInCycle", cycle);

            item.put("directDependents",
                    strings(fileImpact.get("directDependents")));

            item.put("transitiveDependents",
                    strings(fileImpact.get(
                            "transitiveDependents")));

            if (fileImpact.get("maxImpactDepth")
                    instanceof Integer depth && depth >= 0) {
                item.put("maxImpactDepth", depth);
            }

            item.put("action",
                    "Review dependent files for regressions.");

            result.add(item);
        }

        return omitted;
    }

    private int addTestEvidence(
            List<Map<String, Object>> result,
            Map<?, ?> tests) {

        List<Map<?, ?>> recommendations =
                new ArrayList<>(entries(
                        tests.get("recommendedTests")));

        recommendations.sort(
                Comparator.comparingInt(item ->
                        number(item.get("priority"))));

        int count = 0;
        int omitted = 0;

        for (Map<?, ?> test : recommendations) {

            if (!(test.get("file") instanceof String file)
                    || file.isBlank()
                    || !(test.get("priority")
                            instanceof Integer priority)
                    || priority < 1
                    || priority > 4) {
                continue;
            }

            List<String> related =
                    strings(test.get("relatedChangedFiles"));

            if (count >= MAX_TEST_ITEMS) {
                omitted++;
                continue;
            }

            Map<String, Object> item = evidence(
                    "TEST-" + (++count),
                    "TEST_RECOMMENDATION",
                    "REVIEW",
                    "Run recommended test"
            );

            item.put("file", file);
            item.put("testPriority", priority);
            item.put("reasons", strings(test.get("reasons")));
            item.put("relatedChangedFiles", related);
            item.put("relatedChangedFileCount", related.size());

            item.put("action",
                    "Run this test and inspect its results.");

            result.add(item);
        }

        return omitted;
    }

    private void addCoverageEvidence(
            List<Map<String, Object>> result,
            Map<?, ?> coverage,
            Map<?, ?> risk,
            Map<?, ?> impact,
            Map<?, ?> tests) {

        if (!Boolean.TRUE.equals(
                coverage.get("fileCoverageComplete"))) {

            addCoverage(result, "COVERAGE-1",
                    "Changed-file coverage is incomplete",
                    "Verify all changed files before merging.");
        }

        Map<?, ?> patches =
                map(coverage.get("patchCoverage"));

        if (!"COMPLETE".equals(patches.get("status"))) {

            addCoverage(result, "COVERAGE-2",
                    "Patch coverage is incomplete or unavailable",
                    "Inspect missing or truncated diffs manually.");
        }

        if (!"AVAILABLE".equals(impact.get("status"))
                || !Boolean.TRUE.equals(
                        impact.get("graphCoverageComplete"))
                || !Boolean.TRUE.equals(
                        impact.get("changedFileCoverageComplete"))) {

            addCoverage(result, "COVERAGE-3",
                    "Dependency impact coverage is incomplete",
                    "Inspect dependencies outside the analyzed graph.");
        }

        if (!"AVAILABLE".equals(tests.get("status"))) {

            addCoverage(result, "COVERAGE-4",
                    "Test impact evidence is incomplete",
                    "Review additional tests and runtime coverage.");
        }

        Map<?, ?> ai = map(risk.get("aiAnalysis"));

        if (!"COMPLETED".equals(ai.get("status"))) {

            addCoverage(result, "COVERAGE-5",
                    "AI change-risk analysis did not complete",
                    "Review the available findings and diffs manually.");
        }
    }

    private void addCoverage(
            List<Map<String, Object>> result,
            String id,
            String title,
            String action) {

        Map<String, Object> item = evidence(
                id,
                "COVERAGE_LIMITATION",
                "REVIEW",
                title
        );

        item.put("action", action);
        result.add(item);
    }

    private Map<String, Object> evidence(
            String id,
            String category,
            String severity,
            String title) {

        Map<String, Object> item = new LinkedHashMap<>();

        item.put("evidenceId", id);
        item.put("category", category);
        item.put("severity", severity);
        item.put("title", title);

        return item;
    }

    private int rank(Map<String, Object> item) {

        String category =
                String.valueOf(item.get("category"));

        if ("RISK_FINDING".equals(category)) {
            return switch (
                    String.valueOf(item.get("severity"))) {
                case "CRITICAL" -> 0;
                case "HIGH" -> 1;
                case "MEDIUM" -> 3;
                case "LOW" -> 7;
                default -> 8;
            };
        }

        return switch (category) {
            case "COVERAGE_LIMITATION" -> 2;
            case "TEST_RECOMMENDATION" ->
                    number(item.get("testPriority")) == 1
                            ? 4 : 6;
            case "DEPENDENCY_IMPACT" -> 5;
            default -> 9;
        };
    }

    private int severityRank(Object severity) {
        return switch (String.valueOf(severity)) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            case "INFO" -> 4;
            default -> 5;
        };
    }

    private Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> result
                ? result : Map.of();
    }

    private List<Map<?, ?>> entries(Object value) {

        List<Map<?, ?>> result = new ArrayList<>();

        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> entry) {
                    result.add(entry);
                }
            }
        }

        return result;
    }

    private List<String> strings(Object value) {

        List<String> result = new ArrayList<>();

        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text
                        && !text.isBlank()) {
                    result.add(text);
                }
            }
        }

        return List.copyOf(result);
    }

    private int number(Object value) {
        return value instanceof Integer n
                ? Math.max(0, n) : 0;
    }

    private void copyString(
            Map<?, ?> source,
            Map<String, Object> target,
            String key,
            String targetKey) {

        if (source.get(key) instanceof String value
                && !value.isBlank()) {
            target.put(targetKey, value);
        }
    }

    private void copyString(
            Map<?, ?> source,
            Map<String, Object> target,
            String key) {

        if (source.get(key) instanceof String value
                && !value.isBlank()) {
            target.put(key, value);
        }
    }
}
