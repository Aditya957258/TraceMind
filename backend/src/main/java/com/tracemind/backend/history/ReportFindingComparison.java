package com.tracemind.backend.history;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import tools.jackson.databind.JsonNode;

final class ReportFindingComparison {

    private static final int MAX_FINDINGS = 10000;

    private static final Set<String> SEVERITIES = Set.of(
            "CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO");

    private ReportFindingComparison() {
    }

    private record Key(
            String file,
            String rule,
            String source) implements Comparable<Key> {

        @Override
        public int compareTo(Key other) {
            int result = file.compareTo(other.file);

            if (result == 0) {
                result = rule.compareTo(other.rule);
            }

            return result == 0
                    ? source.compareTo(other.source)
                    : result;
        }
    }

    private record Inventory(
            Map<Key, Map<String, Integer>> groups,
            int rejectedCount,
            boolean available) {
    }

    static Map<String, Object> compare(
            AnalysisType type,
            JsonNode previous,
            JsonNode current) {

        Map<String, Object> result = new LinkedHashMap<>();

        if (type == AnalysisType.REPOSITORY_INTELLIGENCE) {
            result.put("status", "UNAVAILABLE");
            result.put("reason",
                    "Repository reports do not contain a complete "
                    + "finding inventory.");
            return result;
        }

        Inventory before = inventory(type, previous);
        Inventory after = inventory(type, current);

        if (!before.available() || !after.available()) {
            result.put("status", "UNAVAILABLE");
            result.put("reason",
                    "Finding inventory is missing or exceeds limits.");
            return result;
        }

        Set<Key> keys = new TreeSet<>();
        keys.addAll(before.groups().keySet());
        keys.addAll(after.groups().keySet());

        List<Map<String, Object>> changes = new ArrayList<>();

        int newlyReported = 0;
        int noLongerReported = 0;
        int persistent = 0;
        int distributionChanged = 0;

        for (Key key : keys) {

            Map<String, Integer> oldCounts =
                    before.groups().getOrDefault(key, Map.of());

            Map<String, Integer> newCounts =
                    after.groups().getOrDefault(key, Map.of());

            int oldTotal = total(oldCounts);
            int newTotal = total(newCounts);

            String status;

            if (oldTotal == 0) {
                status = "NEWLY_REPORTED";
                newlyReported++;
            } else if (newTotal == 0) {
                status = "NO_LONGER_REPORTED";
                noLongerReported++;
            } else if (!oldCounts.equals(newCounts)) {
                status = "DISTRIBUTION_CHANGED";
                distributionChanged++;
            } else {
                status = "PERSISTENT";
                persistent++;
            }

            Map<String, Object> item = new LinkedHashMap<>();

            item.put("file", key.file());
            item.put("rule", key.rule());
            item.put("source", key.source());
            item.put("status", status);
            item.put("previousCount", oldTotal);
            item.put("currentCount", newTotal);
            item.put("previousSeverityCounts", oldCounts);
            item.put("currentSeverityCounts", newCounts);

            changes.add(item);
        }

        result.put("status",
                before.rejectedCount() == 0
                        && after.rejectedCount() == 0
                        ? "AVAILABLE" : "PARTIAL");

        result.put("identityScope", "FILE_RULE_SOURCE_GROUP");
        result.put("newlyReportedGroupCount", newlyReported);
        result.put("noLongerReportedGroupCount", noLongerReported);
        result.put("persistentGroupCount", persistent);
        result.put("distributionChangedGroupCount",
                distributionChanged);

        result.put("previousRejectedCount", before.rejectedCount());
        result.put("currentRejectedCount", after.rejectedCount());
        result.put("groups", changes);

        result.put("interpretation",
                "Groups represent reported finding occurrences, "
                + "not individually tracked defects. "
                + "Disappearance does not establish remediation.");

        return result;
    }

    private static Inventory inventory(
            AnalysisType type, JsonNode report) {

        Map<Key, Map<String, Integer>> groups =
                new LinkedHashMap<>();

        if (report == null || !report.isObject()) {
            return new Inventory(groups, 0, false);
        }

        JsonNode risk = type == AnalysisType.PULL_REQUEST_INTELLIGENCE
                ? report.path("changeRisk") : report;

        JsonNode findings = risk.path("findings");

        if (!findings.isArray() || findings.size() > MAX_FINDINGS) {
            return new Inventory(groups, 0, false);
        }

        int rejected = 0;

        for (JsonNode finding : findings) {

            String file = field(finding, "file", 4096);
            String rule = field(finding, "rule", 512);
            String severity = field(finding, "severity", 20);

            String source = finding.has("source")
                    ? field(finding, "source", 40)
                    : "DETERMINISTIC";

            if (file == null || rule == null
                    || severity == null || source == null
                    || !SEVERITIES.contains(severity)
                    || !Set.of("AI", "DETERMINISTIC").contains(source)) {

                rejected++;
                continue;
            }

            Key key = new Key(file, rule, source);

            groups.computeIfAbsent(
                    key, ignored -> new LinkedHashMap<>())
                    .merge(severity, 1, (left, right) -> left + right);
        }

        return new Inventory(groups, rejected, true);
    }

    private static String field(
            JsonNode node, String key, int maxLength) {

        JsonNode value = node.path(key);

        if (!value.isString()) {
            return null;
        }

        String text = value.stringValue();

        return text.isBlank() || text.length() > maxLength
                ? null : text;
    }

    private static int total(Map<String, Integer> counts) {
        return counts.values().stream()
                .mapToInt(value -> value.intValue())
                .sum();
    }
}
