package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

@Service
public class MergeReadinessService {

    Map<String, Object> assess(
            Map<String, Object> report,
            Map<String, Object> checks) {

        Map<?, ?> pr = map(report.get("pullRequest"));
        Map<?, ?> coverage = map(report.get("coverage"));
        Map<?, ?> risk = map(report.get("changeRisk"));
        Map<?, ?> tests = map(report.get("testImpact"));
        Map<?, ?> impact = map(risk.get("dependencyImpact"));
        Map<?, ?> patch = map(coverage.get("patchCoverage"));
        Map<?, ?> ai = map(risk.get("aiAnalysis"));

        List<Map<String, String>> blockers = new ArrayList<>();
        List<Map<String, String>> review = new ArrayList<>();
        List<Map<String, String>> unknown = new ArrayList<>();

        Object state = pr.get("state");

        if ("closed".equals(state)
                || Boolean.TRUE.equals(pr.get("merged"))) {
            add(blockers, "PR_NOT_OPEN",
                    "The pull request is closed or already merged.");
        } else if (!"open".equals(state)) {
            add(unknown, "PR_STATE_UNKNOWN",
                    "Pull request state could not be verified.");
        }

        if (Boolean.TRUE.equals(pr.get("draft"))) {
            add(blockers, "DRAFT_PR",
                    "The pull request is still a draft.");
        }

        if (!Boolean.TRUE.equals(pr.get("draftStatusKnown"))
                || !(pr.get("draft") instanceof Boolean)) {
            add(unknown, "DRAFT_STATUS_UNKNOWN",
                    "Draft status could not be verified.");
        }

        if (!Boolean.FALSE.equals(pr.get("merged"))
                && !Boolean.TRUE.equals(pr.get("merged"))) {
            add(unknown, "MERGED_STATUS_UNKNOWN",
                    "Merged status could not be verified.");
        }

        if (Boolean.FALSE.equals(pr.get("mergeable"))) {
            add(blockers, "NOT_MERGEABLE",
                    "GitHub reports that the PR is not mergeable.");
        } else if (!Boolean.TRUE.equals(pr.get("mergeable"))) {
            add(unknown, "MERGEABILITY_UNKNOWN",
                    "GitHub mergeability is not yet known.");
        }

        Object mergeState = pr.get("mergeableState");

        if ("dirty".equals(mergeState)
                || "blocked".equals(mergeState)) {
            add(blockers, "GITHUB_MERGE_BLOCKED",
                    "GitHub reports a blocking merge condition.");
        } else if ("behind".equals(mergeState)
                || "unstable".equals(mergeState)
                || "has_hooks".equals(mergeState)
                || "draft".equals(mergeState)) {
            add(review, "GITHUB_MERGE_REVIEW",
                    "GitHub reports a merge condition requiring review.");
        } else if (!"clean".equals(mergeState)) {
            add(unknown, "MERGE_STATE_UNKNOWN",
                    "GitHub merge state is unknown.");
        }

        boolean matchingHead =
                pr.get("headSha") instanceof String head
                && head.matches("[a-fA-F0-9]{40}")
                && checks.get("headSha") instanceof String checkHead
                && head.equalsIgnoreCase(checkHead);

        if (!matchingHead) {
            add(unknown, "CHECK_HEAD_MISMATCH",
                    "CI evidence is not verified for this PR head.");
        } else {
            Object checkStatus = checks.get("status");

            if ("FAILED".equals(checkStatus)) {
                add(blockers, "CI_FAILED",
                        "One or more reported CI checks failed.");
            } else if ("PENDING".equals(checkStatus)) {
                add(review, "CI_PENDING",
                        "Reported CI checks are still pending.");
            }

            if (!Boolean.TRUE.equals(checks.get("coverageComplete"))
                    || (!"PASSED".equals(checkStatus)
                        && !"FAILED".equals(checkStatus)
                        && !"PENDING".equals(checkStatus))) {
                add(unknown, "CI_EVIDENCE_INCOMPLETE",
                        "CI evidence is incomplete or unavailable.");
            }
        }

        if (!Boolean.TRUE.equals(
                coverage.get("fileCoverageComplete"))) {
            add(unknown, "FILE_COVERAGE_INCOMPLETE",
                    "Not all changed files were retrieved.");
        }

        if (!"COMPLETE".equals(patch.get("status"))) {
            add(unknown, "PATCH_COVERAGE_INCOMPLETE",
                    "Complete patch evidence is unavailable.");
        }

        if (!"AVAILABLE".equals(impact.get("status"))
                || !Boolean.TRUE.equals(
                        impact.get("graphCoverageComplete"))
                || !Boolean.TRUE.equals(
                        impact.get("changedFileCoverageComplete"))) {
            add(unknown, "DEPENDENCY_COVERAGE_INCOMPLETE",
                    "Dependency impact coverage is incomplete.");
        }

        if (!"AVAILABLE".equals(tests.get("status"))) {
            add(unknown, "TEST_IMPACT_INCOMPLETE",
                    "Test impact evidence is incomplete.");
        }

        if (!"COMPLETED".equals(ai.get("status"))) {
            add(unknown, "AI_RISK_INCOMPLETE",
                    "AI change-risk analysis did not complete.");
        }

        int high = 0;
        int critical = 0;

        if (risk.get("findings") instanceof List<?> findings) {
            for (Object item : findings) {
                Map<?, ?> finding = map(item);
                Object severity = finding.get("severity");

                if ("CRITICAL".equals(severity)) {
                    critical++;
                } else if ("HIGH".equals(severity)) {
                    high++;
                } else if ("MEDIUM".equals(severity)) {
                    addOnce(review, "MEDIUM_RISK_FINDINGS",
                            "Medium-severity findings require review.");
                } else if (!Set.of("LOW", "INFO").contains(
                        severity == null ? "" : severity)) {
                    addOnce(unknown, "INVALID_RISK_EVIDENCE",
                            "Some risk evidence could not be classified.");
                }
            }
        } else {
            add(unknown, "RISK_FINDINGS_UNAVAILABLE",
                    "Risk findings are unavailable.");
        }

        if (critical > 0) {
            add(blockers, "CRITICAL_RISK_FINDINGS",
                    "Critical-severity findings require resolution.");
        }

        if (high > 0) {
            add(review, "HIGH_RISK_FINDINGS",
                    "High-severity findings require review.");
        }

        Object riskLevel = risk.get("riskLevel");

        if ("CRITICAL".equals(riskLevel)
                || "HIGH".equals(riskLevel)
                || "MODERATE".equals(riskLevel)) {
            add(review, "ELEVATED_CHANGE_RISK",
                    "The reported change-risk level requires review.");
        } else if (!"LOW".equals(riskLevel)) {
            add(unknown, "RISK_LEVEL_UNKNOWN",
                    "Change-risk level is unavailable.");
        }

        String status;

        if (!blockers.isEmpty()) {
            status = "BLOCKED";
        } else if (!review.isEmpty()) {
            status = "REVIEW_REQUIRED";
        } else if (!unknown.isEmpty()) {
            status = "INSUFFICIENT_EVIDENCE";
        } else {
            status = "READY_FOR_REVIEW";
        }

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("status", status);
        result.put("assessmentMode", "DETERMINISTIC");
        result.put("advisoryOnly", true);
        result.put("blockers", List.copyOf(blockers));
        result.put("reviewItems", List.copyOf(review));
        result.put("evidenceGaps", List.copyOf(unknown));
        result.put("evidenceComplete", unknown.isEmpty());
        result.put("criticalFindingCount", critical);
        result.put("highFindingCount", high);
        result.put("ciHeadVerified", matchingHead);
        result.put("requiredChecksVerified", false);
        result.put("branchProtectionVerified", false);
        result.put("approvalsVerified", false);

        result.put("limitations", List.of(
                "This assessment does not authorize merging.",
                "Required checks, approvals and branch protection "
                        + "rules are not verified.",
                "Passing reported checks does not prove merge safety.",
                "Static analysis does not establish runtime correctness.",
                "GitHub evidence may change after collection."
        ));

        return result;
    }

    private Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> data
                ? data : Map.of();
    }

    private void add(
            List<Map<String, String>> items,
            String code, String message) {

        items.add(Map.of(
                "code", code,
                "message", message
        ));
    }

    private void addOnce(
            List<Map<String, String>> items,
            String code, String message) {

        if (items.stream().noneMatch(
                item -> code.equals(item.get("code")))) {
            add(items, code, message);
        }
    }
}
