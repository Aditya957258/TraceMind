package com.tracemind.backend.history;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.tracemind.backend.analysis.PullRequestIntelligenceService;

@Service
public class PullRequestWorkflowService {

    private static final Pattern OWNER =
            Pattern.compile("[A-Za-z0-9-]{1,100}");

    private static final Pattern REPOSITORY =
            Pattern.compile("[A-Za-z0-9_.-]{1,100}");

    private static final Pattern SHA =
            Pattern.compile("[a-fA-F0-9]{40}");

    private final PullRequestIntelligenceService intelligenceService;
    private final AnalysisReportService historyService;

    private final AnalysisReportComparisonService comparisonService;


    public PullRequestWorkflowService(
            PullRequestIntelligenceService intelligenceService,
            AnalysisReportService historyService,
            AnalysisReportComparisonService comparisonService) {

        this.intelligenceService = intelligenceService;
        this.historyService = historyService;
        this.comparisonService = comparisonService;
    }

    public Map<String, Object> analyzeAndSave(
            UUID workspaceId,
            String owner,
            String repository,
            int pullRequestNumber,
            boolean includeAiReview) {

        Objects.requireNonNull(
                workspaceId, "Workspace is required");

        validateTarget(owner, repository, pullRequestNumber);

        Map<String, Object> report =
                intelligenceService.analyze(
                        owner,
                        repository,
                        pullRequestNumber,
                        includeAiReview);

        return persist(
                workspaceId,
                owner,
                repository,
                pullRequestNumber,
                report);
    }

    private Map<String, Object> persist(
            UUID workspaceId,
            String owner,
            String repository,
            int pullRequestNumber,
            Map<String, Object> report) {

        return persistScoped(
                workspaceId, ReportScope.PERSONAL,
                owner, repository, pullRequestNumber, report);
    }

    Map<String, Object> persistScoped(
            UUID workspaceId,
            ReportScope scope,
            String owner,
            String repository,
            int pullRequestNumber,
            Map<String, Object> report) {

        if (report == null
                || !(report.get("pullRequest")
                        instanceof Map<?, ?> pullRequest)) {

            throw new IllegalStateException(
                    "Pull request report metadata is missing");
        }

        String expectedRepository = owner + "/" + repository;

        if (!(report.get("repository") instanceof String actual)
                || !expectedRepository.equalsIgnoreCase(actual)) {

            throw new IllegalStateException(
                    "Pull request report repository mismatch");
        }

        if (!"PULL_REQUEST_INTELLIGENCE".equals(
                report.get("analysisType"))
                || !"1.0".equals(report.get("reportVersion"))) {

            throw new IllegalStateException(
                    "Unsupported pull request report contract");
        }

        Object number = pullRequest.get("number");

        if (!(number instanceof Integer
                || number instanceof Long)
                || ((Number) number).longValue()
                        != pullRequestNumber) {

            throw new IllegalStateException(
                    "Pull request report number mismatch");
        }

        String baseSha = requireSha(
                pullRequest.get("baseSha"));

        String headSha = requireSha(
                pullRequest.get("headSha"));

        AnalysisReport saved = scope == ReportScope.PERSONAL
                ? historyService.save(
                    workspaceId,
                    AnalysisType.PULL_REQUEST_INTELLIGENCE,
                    expectedRepository,
                    null,
                    baseSha,
                    headSha,
                    pullRequestNumber,
                    "1.0",
                    report)
                : historyService.saveScoped(
                workspaceId,
                scope,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                expectedRepository,
                null,
                baseSha,
                headSha,
                pullRequestNumber,
                "1.0",
                report);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("workflowVersion", "1.0");
        result.put("status", "SAVED");
        result.put("reportId", saved.getId());
        result.put("repository", saved.getRepository());
        result.put("pullRequestNumber", pullRequestNumber);
        result.put("baseSha", saved.getBaseSha());
        result.put("headSha", saved.getHeadSha());
        result.put("createdAt", saved.getCreatedAt());
        result.put("reportVersion", saved.getReportVersion());
        result.put("advisoryOnly", true);
        result.put("report", report);

        return result;
    }

    private static String requireSha(Object value) {

        if (!(value instanceof String sha)
                || !SHA.matcher(sha).matches()) {

            throw new IllegalStateException(
                    "Invalid pull request revision metadata");
        }

        return sha;
    }

    private static void validateTarget(
            String owner,
            String repository,
            int number) {

        if (owner == null
                || !OWNER.matcher(owner).matches()
                || repository == null
                || !REPOSITORY.matcher(repository).matches()
                || ".".equals(repository)
                || "..".equals(repository)
                || number <= 0) {

            throw new IllegalArgumentException(
                    "Invalid pull request target");
        }
    }


    public Map<String, Object> compareRevisions(
            UUID workspaceId,
            UUID previousReportId,
            UUID currentReportId) {

        Objects.requireNonNull(workspaceId, "Workspace is required");
        Objects.requireNonNull(previousReportId);
        Objects.requireNonNull(currentReportId);

        AnalysisReport previous = historyService
                .find(workspaceId, previousReportId)
                .orElseThrow(() -> new java.util.NoSuchElementException(
                        "Analysis report not found"));

        AnalysisReport current = historyService
                .find(workspaceId, currentReportId)
                .orElseThrow(() -> new java.util.NoSuchElementException(
                        "Analysis report not found"));

        if (previous.getAnalysisType()
                    != AnalysisType.PULL_REQUEST_INTELLIGENCE
                || current.getAnalysisType()
                    != AnalysisType.PULL_REQUEST_INTELLIGENCE) {

            throw new IllegalArgumentException(
                    "Pull request reports are required");
        }

        if (!Objects.equals(
                previous.getPullRequestNumber(),
                current.getPullRequestNumber())
                || !previous.getRepository().equals(
                        current.getRepository())) {

            throw new IllegalArgumentException(
                    "Reports must belong to the same pull request");
        }

        if (!previous.getBaseSha().equalsIgnoreCase(
                current.getBaseSha())) {

            throw new IllegalArgumentException(
                    "Pull request base revision has changed");
        }

        Map<String, Object> result = new LinkedHashMap<>(
                comparisonService.compare(
                        workspaceId,
                        previousReportId,
                        currentReportId));

        result.put("workflowVersion", "1.0");
        result.put("pullRequestNumber",
                current.getPullRequestNumber());

        result.put("sameBaseRevision", true);

        result.put("headRevisionChanged",
                !previous.getHeadSha().equalsIgnoreCase(
                        current.getHeadSha()));

        return result;
    }

}
