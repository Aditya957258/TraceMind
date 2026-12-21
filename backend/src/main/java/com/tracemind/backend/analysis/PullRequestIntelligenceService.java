package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import org.springframework.stereotype.Service;

@Service
public class PullRequestIntelligenceService {

    private final Semaphore analysisPermit = new Semaphore(1);

    private final PullRequestEvidenceService evidenceService;
    private final ChangeRiskAnalysisService changeRiskService;
    private final RepositorySnapshotFactory snapshotFactory;
    private final PullRequestReviewService reviewService;
    private final PullRequestCheckEvidenceService checkEvidenceService;
    private final MergeReadinessService mergeReadinessService;

    public PullRequestIntelligenceService(
            PullRequestEvidenceService evidenceService,
            ChangeRiskAnalysisService changeRiskService,
            RepositorySnapshotFactory snapshotFactory,
            PullRequestReviewService reviewService,
            PullRequestCheckEvidenceService checkEvidenceService,
            MergeReadinessService mergeReadinessService) {

        this.evidenceService = evidenceService;
        this.changeRiskService = changeRiskService;
        this.snapshotFactory = snapshotFactory;
        this.reviewService = reviewService;
        this.checkEvidenceService = checkEvidenceService;
        this.mergeReadinessService = mergeReadinessService;
    }

    public Map<String, Object> analyze(
            String owner, String repo, int number) {

        return analyze(owner, repo, number, false);
    }

    public Map<String, Object> analyze(
            String owner, String repo, int number,
            boolean includeAiReview) {

        if (!analysisPermit.tryAcquire()) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Pull request intelligence is busy. "
                    + "Please retry shortly.");
        }

        try {
            return analyzeInternal(
                    owner, repo, number, includeAiReview);
        } finally {
            analysisPermit.release();
        }
    }

    private Map<String, Object> analyzeInternal(
            String owner, String repo, int number,
            boolean includeAiReview) {

        PullRequestEvidenceService.Evidence evidence =
                evidenceService.collect(owner, repo, number);

        Map<String, Object> ciChecks =
                checkEvidenceService.collect(
                        owner, repo, evidence.headSha());

        Map<String, Object> changeRisk =
                changeRiskService.analyzePublicEvidence(
                        owner,
                        repo,
                        evidence.baseSha(),
                        evidence.headSha(),
                        "PULL_REQUEST",
                        evidence.files(),
                        snapshotFactory
                );

        Map<String, Object> testImpact = new LinkedHashMap<>();

        if (changeRisk.get("testImpact") instanceof Map<?, ?> raw) {
            for (var entry : raw.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    testImpact.put(key, entry.getValue());
                }
            }
        } else {
            testImpact.put("status", "UNAVAILABLE");
            testImpact.put("recommendedTests", List.of());
            testImpact.put("reason",
                    "Test impact evidence is unavailable.");
        }

        testImpact.put(
                "changedFileCoverageComplete",
                evidence.fileCoverageComplete()
        );

        if (!evidence.fileCoverageComplete()
                && "AVAILABLE".equals(testImpact.get("status"))) {
            testImpact.put("status", "PARTIAL");
        }

        Map<String, Object> riskReport =
                new LinkedHashMap<>(changeRisk);

        riskReport.remove("testImpact");

        Map<String, Object> pullRequest = new LinkedHashMap<>();

        pullRequest.put("number", evidence.number());
        pullRequest.put("title", evidence.title());
        pullRequest.put("state", evidence.state());
        pullRequest.put("draft", evidence.draft());
        pullRequest.put("draftStatusKnown",
                evidence.draftStatusKnown());
        pullRequest.put("merged", evidence.merged());
        pullRequest.put("mergeable", evidence.mergeable());
        pullRequest.put("mergeableState",
                evidence.mergeableState());
        pullRequest.put("baseSha", evidence.baseSha());
        pullRequest.put("headSha", evidence.headSha());

        Map<String, Object> coverage = new LinkedHashMap<>();

        coverage.put(
                "reportedChangedFileCount",
                evidence.reportedChangedFileCount()
        );

        coverage.put(
                "retrievedChangedFileCount",
                evidence.files().size()
        );

        coverage.put(
                "fileCoverageComplete",
                evidence.fileCoverageComplete()
        );

        coverage.put(
                "patchCoverage",
                changeRisk.get("patchCoverage")
        );

        List<String> limitations = new ArrayList<>();

        limitations.add(
                "Dependency impact uses static relationships "
                + "from the base commit."
        );

        limitations.add(
                "Risk findings are advisory and do not establish "
                + "that a pull request is safe to merge."
        );

        limitations.add(
                "Pull request evidence is checked for consistency "
                + "but is not an atomic GitHub snapshot."
        );

        if (!evidence.fileCoverageComplete()) {
            limitations.add(
                    "Changed-file retrieval is incomplete. "
                    + "Risk findings and totals cover retrieved files only."
            );
        }

        if (changeRisk.get("dependencyImpact")
                instanceof Map<?, ?> impact
                && !Boolean.TRUE.equals(
                        impact.get("graphCoverageComplete"))) {

            limitations.add(
                    "Dependency graph coverage is incomplete "
                    + "or unavailable."
            );
        }

        limitations.add(
                "Test recommendations use base-commit dependencies "
                + "and filename conventions, not runtime coverage."
        );

        if (!"AVAILABLE".equals(testImpact.get("status"))) {
            limitations.add(
                    "Test impact evidence is incomplete or unavailable."
            );
        }

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("repository", evidence.repository());
        result.put("reportVersion", "1.0");
        result.put("analysisType", "PULL_REQUEST_INTELLIGENCE");
        result.put("pullRequest", pullRequest);
        result.put("coverage", coverage);
        result.put("changeRisk", riskReport);
        result.put("testImpact", testImpact);
        result.put("limitations", limitations);

        result.put("review",
                reviewService.review(result, includeAiReview));

        result.put("ciChecks", ciChecks);

        result.put("mergeReadiness",
                mergeReadinessService.assess(result, ciChecks));

        return result;
    }
}
