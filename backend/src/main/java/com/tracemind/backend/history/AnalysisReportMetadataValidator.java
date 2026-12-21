package com.tracemind.backend.history;

import java.util.Map;

final class AnalysisReportMetadataValidator {

    private AnalysisReportMetadataValidator() {
    }

    static void validate(
            AnalysisType type,
            String repository,
            String reference,
            String baseSha,
            String headSha,
            Integer pullRequestNumber,
            String version,
            Map<String, Object> report) {

        requireMatch(
                repository,
                report.get("repository"),
                true,
                "repository");

        switch (type) {

            case REPOSITORY_INTELLIGENCE -> {

                requireMatch(version,
                        report.get("reportVersion"),
                        false, "report version");

                requireMatch(reference,
                        report.get("analyzedRef"),
                        false, "analyzed reference");

                if (baseSha != null || headSha != null) {
                    throw new IllegalArgumentException(
                            "Repository report does not establish commit SHAs");
                }

                Object treeSha = report.get("treeSha");

                if (treeSha != null &&
                        (!(treeSha instanceof String sha)
                        || !sha.matches("[a-fA-F0-9]{40}"))) {
                    throw new IllegalArgumentException(
                            "Invalid repository tree SHA");
                }
            }

            case PULL_REQUEST_INTELLIGENCE -> {

                requireMatch(version,
                        report.get("reportVersion"),
                        false, "report version");

                requireMatch(type.name(),
                        report.get("analysisType"),
                        false, "analysis type");

                if (!(report.get("pullRequest")
                        instanceof Map<?, ?> pr)) {
                    throw new IllegalArgumentException(
                            "Pull request metadata is required");
                }

                if (!(pr.get("number") instanceof Integer
                        || pr.get("number") instanceof Long)
                        || ((Number) pr.get("number")).longValue()
                        != pullRequestNumber.longValue()) {
                    throw new IllegalArgumentException(
                            "Pull request number mismatch");
                }

                requireMatch(baseSha,
                        pr.get("baseSha"),
                        true, "base SHA");

                requireMatch(headSha,
                        pr.get("headSha"),
                        true, "head SHA");
            }

            case CHANGE_RISK -> {

                if (!"1.0".equals(version)) {
                    throw new IllegalArgumentException(
                            "Unsupported change risk storage version");
                }

                requireMatch(baseSha,
                        report.get("base"),
                        true, "base SHA");

                requireMatch(headSha,
                        report.get("head"),
                        true, "head SHA");
            }
        }
    }

    private static void requireMatch(
            String expected,
            Object actual,
            boolean ignoreCase,
            String field) {

        if (expected == null ||
                !(actual instanceof String value)
                || !(ignoreCase
                        ? expected.equalsIgnoreCase(value)
                        : expected.equals(value))) {

            throw new IllegalArgumentException(
                    "Report metadata mismatch: " + field);
        }
    }
}
