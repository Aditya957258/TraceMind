package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class PullRequestIntelligenceService {

    private final PullRequestEvidenceService evidenceService;
    private final ChangeRiskAnalysisService changeRiskService;
    private final RepositorySnapshotFactory snapshotFactory;

    public PullRequestIntelligenceService(
            PullRequestEvidenceService evidenceService,
            ChangeRiskAnalysisService changeRiskService,
            RepositorySnapshotFactory snapshotFactory) {

        this.evidenceService = evidenceService;
        this.changeRiskService = changeRiskService;
        this.snapshotFactory = snapshotFactory;
    }

    public Map<String, Object> analyze(
            String owner, String repo, int number) {

        PullRequestEvidenceService.Evidence evidence =
                evidenceService.collect(owner, repo, number);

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

        Map<String, Object> pullRequest = new LinkedHashMap<>();

        pullRequest.put("number", evidence.number());
        pullRequest.put("title", evidence.title());
        pullRequest.put("state", evidence.state());
        pullRequest.put("draft", evidence.draft());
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

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("repository", evidence.repository());
        result.put("reportVersion", "1.0");
        result.put("analysisType", "PULL_REQUEST_INTELLIGENCE");
        result.put("pullRequest", pullRequest);
        result.put("coverage", coverage);
        result.put("changeRisk", changeRisk);
        result.put("limitations", limitations);

        return result;
    }
}
