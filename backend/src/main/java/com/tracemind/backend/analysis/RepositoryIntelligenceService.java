package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

@Service
public class RepositoryIntelligenceService {

    private static final int MAX_RECOMMENDATIONS = 20;

    private static final Set<String> DEBT_RULES = Set.of(
            "Long source file",
            "TODO/FIXME marker",
            "Debug output",
            "Potentially empty exception handler"
    );

    private final RepositoryEvidenceService evidenceService;

    public RepositoryIntelligenceService(
            RepositoryEvidenceService evidenceService) {
        this.evidenceService = evidenceService;
    }

    public Map<String, Object> analyze(
            String owner,
            String repo,
            String ref) {

        return buildReport(
                evidenceService.collect(owner, repo, ref)
        );
    }

    Map<String, Object> buildReport(
            Map<String, Object> evidence) {

        Map<?, ?> metadata = asMap(evidence.get("metadata"));
        Map<?, ?> structure = asMap(evidence.get("structure"));
        Map<?, ?> code = asMap(evidence.get("codeAnalysis"));
        Map<?, ?> dependency =
                asMap(evidence.get("dependencyAnalysis"));

        Map<?, ?> summary = asMap(structure.get("summary"));
        Map<?, ?> coverage = asMap(evidence.get("coverage"));

        Map<String, Object> report = new LinkedHashMap<>();

        for (String key : List.of(
                "repository",
                "defaultBranch",
                "analyzedRef",
                "treeSha")) {
            report.put(key, evidence.get(key));
        }

        report.put("reportVersion", "1.0");
        report.put("analysisMode", "DETERMINISTIC");

        report.put("architecture", architecture(summary, structure));
        report.put("technologyStack", technology(metadata, summary));
        report.put("repositoryHealth", health(code, dependency));

        List<Map<String, Object>> findings = findings(code);

        report.put("technicalDebt", technicalDebt(findings));
        report.put("recommendations",
                recommendations(findings, dependency));

        report.put("coverage", coverage);
        report.put("blobRetrievalStopReason",
                evidence.get("blobRetrievalStopReason"));
        report.put("blobRequestCount", evidence.get("blobRequestCount"));
        report.put("blobBudgetExhausted",
                evidence.get("blobBudgetExhausted"));
        report.put("treeTruncated", evidence.get("treeTruncated"));

        report.put("observations",
                RepositoryObservationCatalog.build(report));

        report.put("limitations", limitations(evidence, coverage));

        return report;
    }

    private Map<String, Object> architecture(
            Map<?, ?> summary,
            Map<?, ?> structure) {

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("topLevelFolders",
                asList(summary.get("topLevelFolders")));
        result.put("detectedAreas",
                asList(summary.get("detectedAreas")));
        result.put("importantFiles",
                asList(summary.get("importantFiles")));

        result.put("fileCount", structure.get("fileCount"));
        result.put("directoryCount", structure.get("directoryCount"));

        result.put("evidenceType", "REPOSITORY_TREE");

        result.put("interpretation",
                "Architecture indicators are derived from repository "
                + "paths and file names, not verified runtime behavior.");

        return result;
    }

    private Map<String, Object> technology(
            Map<?, ?> metadata,
            Map<?, ?> summary) {

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("primaryLanguage",
                metadata.get("primaryLanguage"));

        result.put("repositoryLanguages",
                asMap(metadata.get("languages")));

        result.put("detectedTechnologies",
                asList(summary.get("detectedTechnologies")));

        result.put("languageEvidenceType",
                "GITHUB_REPOSITORY_METADATA");

        result.put("technologyEvidenceType",
                "FILE_PATH_HEURISTIC");

        result.put("interpretation",
                "Technology indicators require manifest or source "
                + "verification before being treated as confirmed.");

        return result;
    }

    private Map<String, Object> health(
            Map<?, ?> code,
            Map<?, ?> dependency) {

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("findingCount", code.get("findingCount"));
        result.put("riskScore", code.get("riskScore"));
        result.put("riskLevel", code.get("riskLevel"));
        result.put("severityCounts", code.get("severityCounts"));

        result.put("codeAnalyzedFileCount",
                code.get("analyzedFileCount"));

        result.put("codeSkippedFileCount",
                code.get("skippedFileCount"));

        result.put("dependencyCount",
                dependency.get("dependencyCount"));

        result.put("unresolvedImportCount",
                dependency.get("unresolvedImportCount"));

        result.put("dependencyAnalyzedFileCount",
                dependency.get("analyzedFileCount"));

        result.put("dependencySkippedFileCount",
                dependency.get("skippedFileCount"));

        result.put("dependencySourceFileCount",
                dependency.get("sourceFileCount"));

        result.put("interpretation",
                "Risk metrics describe detected findings within "
                + "the available analysis coverage. They are not "
                + "an overall repository health score.");

        return result;
    }

    private List<Map<String, Object>> findings(Map<?, ?> code) {

        List<Map<String, Object>> result = new ArrayList<>();

        for (Object item : asList(code.get("findings"))) {
            if (!(item instanceof Map<?, ?> finding)) {
                continue;
            }

            if (!(finding.get("file") instanceof String file)
                    || file.isBlank()
                    || !(finding.get("line") instanceof Number line)
                    || line.longValue() < 1
                    || !(finding.get("rule") instanceof String rule)
                    || rule.isBlank()) {
                continue;
            }

            Map<String, Object> normalized = new LinkedHashMap<>();

            for (String key : List.of(
                    "file", "line", "severity", "rule",
                    "explanation", "recommendation")) {
                normalized.put(key, finding.get(key));
            }

            normalized.put("evidenceId",
                    "CODE-" + (result.size() + 1));

            result.add(normalized);
        }

        return result;
    }

    private List<Map<String, Object>> technicalDebt(
            List<Map<String, Object>> findings) {

        return findings.stream()
                .filter(finding ->
                        DEBT_RULES.contains(String.valueOf(finding.get("rule"))))
                .toList();
    }

    private List<Map<String, Object>> recommendations(
            List<Map<String, Object>> findings,
            Map<?, ?> dependency) {

        List<Map<String, Object>> candidates =
                new ArrayList<>(findings);

        int index = 0;

        for (Object item : asList(
                dependency.get("unresolvedImports"))) {

            if (!(item instanceof Map<?, ?> unresolved)
                    || !(unresolved.get("source") instanceof String source)
                    || source.isBlank()
                    || !(unresolved.get("import") instanceof String target)
                    || target.isBlank()) {
                continue;
            }

            Map<String, Object> finding = new LinkedHashMap<>();

            finding.put("evidenceId", "DEP-" + (++index));
            finding.put("file", source);
            finding.put("line", null);
            finding.put("severity", "REVIEW");
            finding.put("rule", "Unresolved import");
            finding.put("recommendation",
                    "Review import " + target
                    + " against repository paths and build configuration. "
                    + "Static resolution may be incomplete.");

            candidates.add(finding);
        }

        return candidates.stream()
                .filter(finding ->
                        finding.get("recommendation") instanceof String text
                        && !text.isBlank())
                .sorted(Comparator.comparingInt(
                        finding -> priority(finding.get("severity"))))
                .limit(MAX_RECOMMENDATIONS)
                .map(finding -> {
                    Map<String, Object> recommendation =
                            new LinkedHashMap<>();

                    recommendation.put("evidenceId",
                            finding.get("evidenceId"));
                    recommendation.put("file", finding.get("file"));
                    recommendation.put("line", finding.get("line"));
                    recommendation.put("rule", finding.get("rule"));
                    recommendation.put("severity",
                            finding.get("severity"));
                    recommendation.put("action",
                            finding.get("recommendation"));

                    return recommendation;
                })
                .toList();
    }

    private int priority(Object severity) {
        return switch (String.valueOf(severity)) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            case "REVIEW" -> 4;
            default -> 5;
        };
    }

    private List<String> limitations(
            Map<String, Object> evidence,
            Map<?, ?> coverage) {

        List<String> result = new ArrayList<>();

        result.add(
                "Static analysis does not establish runtime correctness.");

        result.add(
                "GitHub language statistics are repository-level "
                + "metadata and may differ from the analyzed reference.");

        for (String section : List.of(
                "metadata", "structure",
                "codeAnalysis", "dependencyAnalysis")) {

            Object status = coverage.get(section);

            if ("UNAVAILABLE".equals(status)) {
                result.add(section + " evidence is unavailable.");
            } else if ("PARTIAL".equals(status)) {
                result.add(section + " evidence is incomplete.");
            } else if (!"AVAILABLE".equals(status)) {
                result.add(section + " coverage is unknown.");
            }
        }

        if (Boolean.TRUE.equals(evidence.get("treeTruncated"))) {
            result.add("GitHub returned a truncated repository tree.");
        }

        if (Boolean.TRUE.equals(evidence.get("blobBudgetExhausted"))) {
            result.add("Source retrieval stopped because of a request limit, deadline, or upstream failure.");
        }

        result.add(
                "Recommendations are limited to the first "
                + MAX_RECOMMENDATIONS
                + " eligible findings ordered by severity, "
                + "followed by dependency review items.");

        return result;
    }

    private Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private List<?> asList(Object value) {
        return value instanceof List<?> list ? list : List.of();
    }
}
