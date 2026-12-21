package com.tracemind.backend.history;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

final class ReportCoverageComparison {

    private ReportCoverageComparison() {
    }

    private record Coverage(
            List<String> limitations,
            List<String> unknowns) {

        String status() {
            if (!unknowns.isEmpty()) {
                return "UNVERIFIED";
            }

            return limitations.isEmpty()
                    ? "COMPLETE" : "LIMITED";
        }
    }

    static Map<String, Object> compare(
            AnalysisType type,
            JsonNode previous,
            JsonNode current) {

        Coverage before = inspect(type, previous);
        Coverage after = inspect(type, current);

        String status;

        if ("UNVERIFIED".equals(before.status())
                || "UNVERIFIED".equals(after.status())) {

            status = "UNVERIFIED";

        } else if ("LIMITED".equals(before.status())
                || "LIMITED".equals(after.status())) {

            status = "LIMITED";

        } else {
            status = "COMPARABLE";
        }

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("status", status);
        result.put("previousCoverage", describe(before));
        result.put("currentCoverage", describe(after));

        result.put("identicalAnalysisScopeVerified", false);
        result.put("identicalConfigurationVerified", false);
        result.put("qualityImprovementVerified", false);

        result.put("interpretation",
                "Coverage describes reported evidence availability. "
                + "Comparable coverage does not establish identical "
                + "analysis scope, configuration, model behavior "
                + "or defect remediation.");

        return result;
    }

    private static Coverage inspect(
            AnalysisType type, JsonNode report) {

        List<String> limitations = new ArrayList<>();
        List<String> unknowns = new ArrayList<>();

        if (report == null || !report.isObject()) {
            unknowns.add("REPORT_MISSING");
            return new Coverage(limitations, unknowns);
        }

        if (type == AnalysisType.REPOSITORY_INTELLIGENCE) {

            JsonNode coverage = report.path("coverage");

            for (String section : List.of(
                    "metadata", "structure",
                    "codeAnalysis", "dependencyAnalysis")) {

                checkStatus(
                        coverage.path(section),
                        "AVAILABLE",
                        List.of("PARTIAL", "UNAVAILABLE"),
                        section,
                        limitations, unknowns);
            }

            checkBoolean(
                    report.path("treeTruncated"),
                    false, "TREE_TRUNCATED",
                    limitations, unknowns);

            checkBoolean(
                    report.path("blobBudgetExhausted"),
                    false, "BLOB_BUDGET_EXHAUSTED",
                    limitations, unknowns);

        } else {

            JsonNode risk = report;

            if (type == AnalysisType.PULL_REQUEST_INTELLIGENCE) {

                risk = report.path("changeRisk");

                checkBoolean(
                        report.path("coverage")
                                .path("fileCoverageComplete"),
                        true, "CHANGED_FILE_COVERAGE",
                        limitations, unknowns);
            }

            checkStatus(
                    risk.path("patchCoverage").path("status"),
                    "COMPLETE",
                    List.of("PARTIAL", "NONE"),
                    "PATCH_COVERAGE",
                    limitations, unknowns);

            checkStatus(
                    risk.path("aiAnalysis").path("status"),
                    "COMPLETED",
                    List.of("FAILED", "DISABLED", "NO_PATCHES"),
                    "AI_ANALYSIS",
                    limitations, unknowns);

            JsonNode dependency = risk.path("dependencyImpact");

            checkStatus(
                    dependency.path("status"),
                    "AVAILABLE",
                    List.of("PARTIAL", "UNAVAILABLE"),
                    "DEPENDENCY_IMPACT",
                    limitations, unknowns);

            checkBoolean(
                    dependency.path("graphCoverageComplete"),
                    true, "DEPENDENCY_GRAPH_COVERAGE",
                    limitations, unknowns);

            checkBoolean(
                    dependency.path("changedFileCoverageComplete"),
                    true, "CHANGED_SOURCE_COVERAGE",
                    limitations, unknowns);

            checkBoolean(
                    dependency.path("advancedMetricsComplete"),
                    true, "ADVANCED_METRICS_COVERAGE",
                    limitations, unknowns);

            if (type == AnalysisType.CHANGE_RISK) {
                unknowns.add(
                        "FULL_COMPARE_FILE_COVERAGE_NOT_ESTABLISHED");
            }
        }

        return new Coverage(limitations, unknowns);
    }

    private static void checkStatus(
            JsonNode node,
            String expected,
            List<String> knownLimited,
            String field,
            List<String> limitations,
            List<String> unknowns) {

        if (!node.isTextual()) {
            unknowns.add(field);
            return;
        }

        String value = node.stringValue();

        if (expected.equals(value)) {
            return;
        }

        if (knownLimited.contains(value)) {
            limitations.add(field + ":" + value);
        } else {
            unknowns.add(field);
        }
    }

    private static void checkBoolean(
            JsonNode node,
            boolean expected,
            String field,
            List<String> limitations,
            List<String> unknowns) {

        if (!node.isBoolean()) {
            unknowns.add(field);
        } else if (node.booleanValue() != expected) {
            limitations.add(field);
        }
    }

    private static Map<String, Object> describe(
            Coverage coverage) {

        return Map.of(
                "status", coverage.status(),
                "limitations", coverage.limitations(),
                "unknowns", coverage.unknowns());
    }
}
