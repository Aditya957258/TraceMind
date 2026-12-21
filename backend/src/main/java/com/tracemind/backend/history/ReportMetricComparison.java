package com.tracemind.backend.history;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import tools.jackson.databind.JsonNode;

final class ReportMetricComparison {

    private ReportMetricComparison() {
    }

    static Map<String, Object> compare(
            AnalysisType type,
            JsonNode previous,
            JsonNode current) {

        Objects.requireNonNull(type, "Analysis type is required");

        JsonNode before = metrics(type, previous);
        JsonNode after = metrics(type, current);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("riskScore",
                difference(before, after, "riskScore", 100));

        result.put("findingCount",
                difference(before, after,
                        "findingCount", Integer.MAX_VALUE));

        Map<String, Object> severity = new LinkedHashMap<>();

        for (String key : new String[]{"high", "medium", "low"}) {
            severity.put(key, difference(
                    before.path("severityCounts"),
                    after.path("severityCounts"),
                    key,
                    Integer.MAX_VALUE));
        }

        result.put("severityCounts", severity);

        result.put("previousRiskLevel", riskLevel(before));
        result.put("currentRiskLevel", riskLevel(after));

        result.put("interpretation",
                "Differences describe reported metrics only. "
                + "They do not establish improved or degraded "
                + "code quality without comparable evidence coverage.");

        return result;
    }

    private static JsonNode metrics(
            AnalysisType type, JsonNode report) {

        if (report == null || !report.isObject()) {
            throw new IllegalArgumentException(
                    "Invalid analysis report");
        }

        return switch (type) {
            case REPOSITORY_INTELLIGENCE ->
                    report.path("repositoryHealth");

            case PULL_REQUEST_INTELLIGENCE ->
                    report.path("changeRisk");

            case CHANGE_RISK -> report;
        };
    }

    private static Map<String, Object> difference(
            JsonNode before,
            JsonNode after,
            String field,
            int maximum) {

        Integer previous = validInteger(before.path(field), maximum);
        Integer current = validInteger(after.path(field), maximum);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("previous", previous);
        result.put("current", current);

        if (previous == null || current == null) {
            result.put("status", "UNAVAILABLE");
            result.put("delta", null);
            result.put("direction", "UNKNOWN");
            return result;
        }

        long delta = (long) current - previous;

        result.put("status", "AVAILABLE");
        result.put("delta", delta);

        result.put("direction",
                delta > 0 ? "INCREASED"
                        : delta < 0 ? "DECREASED"
                        : "UNCHANGED");

        return result;
    }

    private static Integer validInteger(
            JsonNode node, int maximum) {

        if (!node.isIntegralNumber()
                || !node.canConvertToInt()) {
            return null;
        }

        int value = node.intValue();

        return value >= 0 && value <= maximum
                ? value : null;
    }

    private static String riskLevel(JsonNode metrics) {

        Integer score = validInteger(
                metrics.path("riskScore"), 100);

        JsonNode level = metrics.path("riskLevel");

        if (score == null || !level.isTextual()) {
            return "UNKNOWN";
        }

        String expected = score >= 75 ? "CRITICAL"
                : score >= 50 ? "HIGH"
                : score >= 20 ? "MODERATE"
                : "LOW";

        return expected.equals(level.stringValue())
                ? expected : "UNKNOWN";
    }
}
