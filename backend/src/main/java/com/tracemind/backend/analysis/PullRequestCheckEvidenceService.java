package com.tracemind.backend.analysis;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
public class PullRequestCheckEvidenceService {

    private static final int MAX_CHECKS = 100;

    private static final Set<String> FAILED_CONCLUSIONS =
            Set.of("failure", "timed_out", "cancelled",
                    "action_required", "startup_failure",
                    "stale");

    private final RestClient github;

    public PullRequestCheckEvidenceService() {
        this(RepositorySnapshotFactory.publicGitHubClient());
    }

    PullRequestCheckEvidenceService(RestClient.Builder builder) {
        this.github = builder
                .baseUrl("https://api.github.com")
                .defaultHeader(
                        "Accept", "application/vnd.github+json")
                .defaultHeader(
                        "X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    Map<String, Object> collect(
            String owner, String repo, String headSha) {

        validateName(owner);
        validateName(repo);

        if (headSha == null
                || !headSha.matches("[a-fA-F0-9]{40}")) {
            throw new IllegalArgumentException(
                    "Invalid pull request head SHA.");
        }

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("headSha", headSha);
        result.put("requiredChecksVerified", false);
        result.put("branchProtectionVerified", false);

        Map<String, Object> runs =
                collectCheckRuns(owner, repo, headSha);

        Map<String, Object> statuses =
                collectCommitStatuses(owner, repo, headSha);

        result.put("checkRuns", runs);
        result.put("commitStatuses", statuses);

        String runState = (String) runs.get("status");
        String commitState = (String) statuses.get("status");

        boolean complete =
                Boolean.TRUE.equals(runs.get("coverageComplete"))
                && Boolean.TRUE.equals(
                        statuses.get("coverageComplete"));

        String overall;

        if ("FAILED".equals(runState)
                || "FAILED".equals(commitState)) {
            overall = "FAILED";
        } else if ("UNAVAILABLE".equals(runState)
                && "UNAVAILABLE".equals(commitState)) {
            overall = "UNAVAILABLE";
        } else if ("PENDING".equals(runState)
                || "PENDING".equals(commitState)) {
            overall = "PENDING";
        } else if (!complete
                || "PARTIAL".equals(runState)
                || "PARTIAL".equals(commitState)) {
            overall = "PARTIAL";
        } else if ("NO_CHECKS".equals(runState)
                && "NO_CHECKS".equals(commitState)) {
            overall = "NO_CHECKS";
        } else if ("PASSED".equals(runState)
                || "PASSED".equals(commitState)) {
            overall = "PASSED";
        } else {
            overall = "PARTIAL";
        }

        result.put("status", overall);
        result.put("coverageComplete", complete);

        result.put("limitations", List.of(
                "Only reported checks for the supplied head "
                + "commit are evaluated.",
                "Required checks, approvals and branch "
                + "protection rules are not verified.",
                "Passing reported checks does not establish "
                + "merge safety."
        ));

        return result;
    }

    private Map<String, Object> collectCheckRuns(
            String owner, String repo, String sha) {

        try {
            Map<?, ?> response = github.get()
                    .uri("/repos/{owner}/{repo}/commits/{sha}"
                            + "/check-runs?per_page=100"
                            + "&filter=latest",
                            owner, repo, sha)
                    .retrieve()
                    .body(Map.class);

            if (response == null
                    || !(response.get("total_count")
                            instanceof Integer total)
                    || total < 0
                    || !(response.get("check_runs")
                            instanceof List<?> checks)
                    || checks.size() > MAX_CHECKS
                    || checks.size() > total) {
                return unavailable("Invalid check-run evidence.");
            }

            int passed = 0;
            int failed = 0;
            int pending = 0;
            int neutral = 0;
            int unknown = 0;

            Set<Long> checkIds = new java.util.HashSet<>();

            for (Object item : checks) {

                if (!(item instanceof Map<?, ?> check)
                        || !(check.get("id") instanceof Number id)
                        || !(id instanceof Integer || id instanceof Long)
                        || id.longValue() <= 0
                        || !checkIds.add(id.longValue())
                        || !(check.get("head_sha")
                                instanceof String checkSha)
                        || !sha.equalsIgnoreCase(checkSha)
                        || !(check.get("status")
                                instanceof String status)) {
                    unknown++;
                    continue;
                }

                if (Set.of("queued", "in_progress",
                        "requested", "waiting", "pending")
                        .contains(status)) {
                    pending++;
                    continue;
                }

                if (!"completed".equals(status)
                        || !(check.get("conclusion")
                                instanceof String conclusion)) {
                    unknown++;
                    continue;
                }

                if ("success".equals(conclusion)) {
                    passed++;
                } else if (FAILED_CONCLUSIONS
                        .contains(conclusion)) {
                    failed++;
                } else if ("neutral".equals(conclusion)
                        || "skipped".equals(conclusion)) {
                    neutral++;
                } else {
                    unknown++;
                }
            }

            boolean complete =
                    checks.size() == total && unknown == 0;

            String status;

            if (failed > 0) {
                status = "FAILED";
            } else if (pending > 0) {
                status = "PENDING";
            } else if (!complete) {
                status = "PARTIAL";
            } else if (total == 0) {
                status = "NO_CHECKS";
            } else if (passed > 0 && neutral == 0) {
                status = "PASSED";
            } else {
                status = "PARTIAL";
            }

            Map<String, Object> result = new LinkedHashMap<>();

            result.put("status", status);
            result.put("coverageComplete", complete);
            result.put("reportedCount", total);
            result.put("retrievedCount", checks.size());
            result.put("passedCount", passed);
            result.put("failedCount", failed);
            result.put("pendingCount", pending);
            result.put("neutralOrSkippedCount", neutral);
            result.put("unknownCount", unknown);

            return result;

        } catch (RestClientException ex) {
            return unavailable(
                    "GitHub check-run retrieval failed.");
        }
    }

    private Map<String, Object> collectCommitStatuses(
            String owner, String repo, String sha) {

        try {
            Map<?, ?> response = github.get()
                    .uri("/repos/{owner}/{repo}/commits/{sha}"
                            + "/status?per_page=100",
                            owner, repo, sha)
                    .retrieve()
                    .body(Map.class);

            if (response == null
                    || !(response.get("sha")
                            instanceof String responseSha)
                    || !sha.equalsIgnoreCase(responseSha)
                    || !(response.get("total_count")
                            instanceof Integer total)
                    || total < 0
                    || !(response.get("state")
                            instanceof String state)
                    || !Set.of("success", "failure",
                            "error", "pending").contains(state)
                    || !(response.get("statuses")
                            instanceof List<?> statuses)
                    || statuses.size() > MAX_CHECKS
                    || statuses.size() > total) {
                return unavailable(
                        "Invalid commit-status evidence.");
            }

            Set<String> contexts = new java.util.HashSet<>();
            int unknown = 0;
            int failed = 0;
            int pending = 0;

            for (Object item : statuses) {
                if (!(item instanceof Map<?, ?> entry)
                        || !(entry.get("context") instanceof String context)
                        || context.isBlank()
                        || !contexts.add(context)
                        || !(entry.get("state") instanceof String entryState)
                        || !Set.of("success", "failure", "error", "pending")
                                .contains(entryState)) {
                    unknown++;
                    continue;
                }

                if ("failure".equals(entryState)
                        || "error".equals(entryState)) {
                    failed++;
                } else if ("pending".equals(entryState)) {
                    pending++;
                }
            }

            boolean complete = statuses.size() == total
                    && unknown == 0;

            String status;

            if (failed > 0
                    || "failure".equals(state)
                    || "error".equals(state)) {
                status = "FAILED";
            } else if (pending > 0) {
                status = "PENDING";
            } else if (!complete) {
                status = "PARTIAL";
            } else if (total == 0) {
                status = "NO_CHECKS";
            } else if ("success".equals(state)) {
                status = "PASSED";
            } else if ("pending".equals(state)) {
                status = "PENDING";
            } else {
                status = "PARTIAL";
                complete = false;
            }

            Map<String, Object> result = new LinkedHashMap<>();

            result.put("status", status);
            result.put("coverageComplete", complete);
            result.put("reportedCount", total);
            result.put("retrievedCount", statuses.size());

            return result;

        } catch (RestClientException ex) {
            return unavailable(
                    "GitHub commit-status retrieval failed.");
        }
    }

    private Map<String, Object> unavailable(String reason) {

        return Map.of(
                "status", "UNAVAILABLE",
                "coverageComplete", false,
                "reason", reason
        );
    }

    private void validateName(String value) {

        if (value == null
                || !value.matches("[A-Za-z0-9_.-]{1,100}")
                || ".".equals(value)
                || "..".equals(value)) {
            throw new IllegalArgumentException(
                    "Invalid GitHub repository identifier.");
        }
    }
}
