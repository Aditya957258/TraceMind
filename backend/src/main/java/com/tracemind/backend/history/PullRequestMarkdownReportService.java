package com.tracemind.backend.history;

import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class PullRequestMarkdownReportService {

    private static final int MAX_TEXT_LENGTH = 2000;
    private static final int MAX_REPORT_BYTES = 512 * 1024;

    public String generate(Map<String, Object> report) {

        if (report == null
                || !"PULL_REQUEST_INTELLIGENCE".equals(
                        report.get("analysisType"))
                || !"1.0".equals(report.get("reportVersion"))) {

            throw new IllegalArgumentException(
                    "Unsupported pull request report");
        }

        Map<?, ?> pr = map(report.get("pullRequest"));
        Map<?, ?> risk = map(report.get("changeRisk"));
        Map<?, ?> review = map(report.get("review"));
        Map<?, ?> readiness = map(report.get("mergeReadiness"));
        Map<?, ?> checks = map(report.get("ciChecks"));
        Map<?, ?> coverage = map(report.get("coverage"));

        StringBuilder out = new StringBuilder();

        out.append("# TraceMind — Pull Request Review\n\n");
        out.append("> Client-supplied analysis snapshot. "
                + "Authenticity has not been verified.\n\n");

        out.append("> Advisory analysis. Not authorization to merge.\n\n");

        out.append("## Pull Request Details\n\n");

        field(out, "Repository", report.get("repository"));
        field(out, "Pull request", pr.get("number"));
        field(out, "Title", pr.get("title"));
        field(out, "State", pr.get("state"));
        field(out, "Base revision", pr.get("baseSha"));
        field(out, "Head revision", pr.get("headSha"));
        field(out, "Source report version",
                report.get("reportVersion"));

        out.append("\n## Executive Summary\n\n");

        field(out, "Merge readiness", readiness.get("status"));
        field(out, "Risk level", risk.get("riskLevel"));
        field(out, "Risk score (0–100)", risk.get("riskScore"));
        field(out, "Reported findings", risk.get("findingCount"));
        field(out, "Review mode", review.get("analysisMode"));
        field(out, "Reported CI status", checks.get("status"));

        out.append("\n## Evidence Coverage\n\n");

        field(out, "Changed files reported",
                coverage.get("reportedChangedFileCount"));

        field(out, "Changed files retrieved",
                coverage.get("retrievedChangedFileCount"));

        field(out, "File coverage complete",
                coverage.get("fileCoverageComplete"));

        field(out, "Patch coverage",
                map(coverage.get("patchCoverage")).get("status"));

        field(out, "AI risk analysis",
                map(risk.get("aiAnalysis")).get("status"));

        field(out, "CI head verified",
                readiness.get("ciHeadVerified"));

        field(out, "Required checks verified",
                readiness.get("requiredChecksVerified"));

        field(out, "Branch protection verified",
                readiness.get("branchProtectionVerified"));

        field(out, "Approvals verified",
                readiness.get("approvalsVerified"));

        appendEvidenceDetails(out, report);

        out.append("\n## Important Notice\n\n");

        out.append(
                "This report represents collected analysis evidence. "
                + "It does not establish runtime correctness, "
                + "security assurance or merge safety.\n");

        String result = out.toString();

        if (result.getBytes(
                java.nio.charset.StandardCharsets.UTF_8).length
                > MAX_REPORT_BYTES) {

            throw new IllegalArgumentException(
                    "Report exceeds the maximum export size");
        }

        return result;
    }

    private static void field(
            StringBuilder out,
            String label,
            Object value) {

        out.append("- **")
                .append(label)
                .append(":** ")
                .append(safeText(value))
                .append('\n');
    }

    private static Map<?, ?> map(Object value) {

        return value instanceof Map<?, ?> data
                ? data : Map.of();
    }


    private static String safeText(Object value) {

        if (!(value instanceof String)
                && !(value instanceof Number)
                && !(value instanceof Boolean)) {

            return "Unavailable";
        }

        String text = value.toString()
                .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}\\p{Cs}]", " ")
                .strip();

        if (text.isBlank()) {
            return "Unavailable";
        }

        int count = text.codePointCount(0, text.length());

        if (count > MAX_TEXT_LENGTH) {

            text = text.substring(
                    0, text.offsetByCodePoints(
                            0, MAX_TEXT_LENGTH))
                    + " [truncated]";
        }

        StringBuilder escaped = new StringBuilder();

        text.codePoints().forEach(cp -> {

            if (cp >= 33 && cp <= 126
                    && !Character.isLetterOrDigit(cp)) {

                escaped.append("&#")
                        .append(cp)
                        .append(';');

            } else {
                escaped.appendCodePoint(cp);
            }
        });

        return escaped.toString();
    }

    private static final int MAX_SECTION_ITEMS = 50;

    private static void appendEvidenceDetails(
            StringBuilder out,
            Map<String, Object> report) {

        Map<?, ?> risk = map(report.get("changeRisk"));
        Map<?, ?> review = map(report.get("review"));
        Map<?, ?> readiness = map(report.get("mergeReadiness"));
        Map<?, ?> impact = map(risk.get("dependencyImpact"));
        Map<?, ?> tests = map(report.get("testImpact"));
        Map<?, ?> checks = map(report.get("ciChecks"));

        section(out, "Merge Blockers");

        entries(out, readiness.get("blockers"),
                "code", "message");

        section(out, "Required Review Actions");

        entries(out, readiness.get("reviewItems"),
                "code", "message");

        section(out, "Risk Findings");

        entries(out, risk.get("findings"),
                "severity", "rule", "file",
                "source", "explanation", "recommendation");

        section(out, "Prioritized Review Evidence");

        entries(out, review.get("prioritizedEvidence"),
                "evidenceId", "category", "severity",
                "file", "title", "message",
                "rule", "line", "confidence",
                "testPriority", "reasons",
                "relatedChangedFiles", "affectedFileCount",
                "maxImpactDepth", "participatesInCycle",
                "explanation", "recommendation", "action");

        section(out, "Dependency Impact");

        field(out, "Analysis status", impact.get("status"));

        field(out, "Unique affected files",
                impact.get("uniqueAffectedFileCount"));

        field(out, "Affected files outside change set",
                impact.get("affectedFilesOutsideChangeSetCount"));

        field(out, "Maximum impact depth",
                impact.get("maxImpactDepth"));

        field(out, "Graph coverage complete",
                impact.get("graphCoverageComplete"));

        field(out, "Changed file coverage complete",
                impact.get("changedFileCoverageComplete"));

        field(out, "Impact scope", impact.get("impactScope"));

        out.append("\nAffected files:\n\n");

        values(out, impact.get("affectedFiles"));

        section(out, "Recommended Tests");

        field(out, "Test analysis status", tests.get("status"));

        field(out, "Analysis scope",
                tests.get("analysisScope"));

        field(out, "Candidate tests",
                tests.get("candidateTestCount"));

        field(out, "Recommended test count",
                tests.get("recommendedTestCount"));

        field(out, "Test inventory complete",
                tests.get("testInventoryComplete"));

        field(out, "Changed file coverage complete",
                tests.get("changedFileCoverageComplete"));

        field(out, "Graph coverage complete",
                tests.get("graphCoverageComplete"));

        field(out, "Recommendations truncated",
                tests.get("recommendationsTruncated"));

        entries(out, tests.get("recommendedTests"),
                "file", "priority", "reasons",
                "relatedChangedFiles");

        field(out, "Test analysis note", tests.get("note"));

        section(out, "Continuous Integration");

        field(out, "Reported status", checks.get("status"));
        field(out, "Evidence head", checks.get("headSha"));

        field(out, "Coverage complete",
                checks.get("coverageComplete"));

        section(out, "Evidence Gaps");

        entries(out, readiness.get("evidenceGaps"),
                "code", "message");

        section(out, "Review Evidence Coverage");

        Map<?, ?> reviewCoverage = map(review.get("coverage"));

        field(out, "Available evidence",
                reviewCoverage.get("availableEvidenceCount"));

        field(out, "Retained evidence",
                reviewCoverage.get("retainedEvidenceCount"));

        field(out, "Catalog truncated",
                reviewCoverage.get("catalogTruncated"));

        field(out, "Omitted evidence",
                reviewCoverage.get("catalogOmittedEvidenceCount"));

        field(out, "AI submitted evidence",
                reviewCoverage.get("submittedEvidenceCount"));

        section(out, "Analysis Limitations");
        values(out, report.get("limitations"));

        section(out, "Review Limitations");
        values(out, review.get("limitations"));

        section(out, "Merge Assessment Limitations");
        values(out, readiness.get("limitations"));
    }

    private static void section(
            StringBuilder out, String title) {

        out.append("\n## ")
                .append(title)
                .append("\n\n");
    }

    private static void entries(
            StringBuilder out,
            Object value,
            String... fields) {

        if (!(value instanceof java.util.List<?> items)) {
            out.append("Evidence unavailable.\n");
            return;
        }

        if (items.isEmpty()) {
            out.append("No entries reported.\n");
            return;
        }

        int limit = Math.min(items.size(), MAX_SECTION_ITEMS);

        for (int i = 0; i < limit; i++) {

            Map<?, ?> item = map(items.get(i));

            out.append("### Entry ")
                    .append(i + 1)
                    .append("\n\n");

            boolean found = false;

            for (String key : fields) {

                Object entry = item.get(key);

                if (entry instanceof String
                        || entry instanceof Number
                        || entry instanceof Boolean) {

                    field(out, key, entry);
                    found = true;

                } else if (entry instanceof java.util.List<?> list) {

                    out.append("**").append(key)
                            .append(":**\n\n");

                    values(out, list);
                    found = true;
                }
            }

            if (!found) {
                out.append("Entry details unavailable.\n");
            }

            out.append('\n');
        }

        appendOmitted(out, items.size(), limit);
    }

    private static void values(
            StringBuilder out, Object value) {

        if (!(value instanceof java.util.List<?> items)) {
            out.append("Evidence unavailable.\n");
            return;
        }

        if (items.isEmpty()) {
            out.append("No entries reported.\n");
            return;
        }

        int limit = Math.min(items.size(), MAX_SECTION_ITEMS);

        for (int i = 0; i < limit; i++) {

            out.append("- ")
                    .append(safeText(items.get(i)))
                    .append('\n');
        }

        appendOmitted(out, items.size(), limit);
    }

    private static void appendOmitted(
            StringBuilder out, int total, int displayed) {

        if (total > displayed) {

            out.append("\n> Export limit: ")
                    .append(total - displayed)
                    .append(" additional entries omitted. ")
                    .append("Inspect the original analysis.\n");
        }
    }

}
