package com.tracemind.backend.analysis;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RepositoryEvidenceService {

    private final RepositorySnapshotFactory snapshotFactory;
    private final GitHubAnalysisService metadataService;
    private final RepositoryStructureService structureService;
    private final CodeAnalysisService codeService;
    private final DependencyAnalysisService dependencyService;

    public RepositoryEvidenceService(
            RepositorySnapshotFactory snapshotFactory,
            GitHubAnalysisService metadataService,
            RepositoryStructureService structureService,
            CodeAnalysisService codeService,
            DependencyAnalysisService dependencyService) {

        this.snapshotFactory = snapshotFactory;
        this.metadataService = metadataService;
        this.structureService = structureService;
        this.codeService = codeService;
        this.dependencyService = dependencyService;
    }

    public Map<String, Object> collect(
            String owner,
            String repo,
            String ref) {

        RepositorySnapshot snapshot =
                snapshotFactory.create(owner, repo, ref);

        Map<String, Object> evidence = new LinkedHashMap<>();
        Map<String, Object> coverage = new LinkedHashMap<>();

        evidence.put("repository", owner + "/" + repo);
        evidence.put("defaultBranch", snapshot.defaultBranch());
        evidence.put("analyzedRef", snapshot.analyzedRef());
        evidence.put("treeSha", snapshot.treeSha());

        collectSection(
                "metadata",
                () -> metadataService.analyzeRepository(snapshot),
                evidence,
                coverage
        );

        collectSection(
                "structure",
                () -> structureService.getRepositoryStructure(snapshot),
                evidence,
                coverage
        );

        collectSection(
                "codeAnalysis",
                () -> codeService.analyze(snapshot),
                evidence,
                coverage
        );

        collectSection(
                "dependencyAnalysis",
                () -> dependencyService.analyze(snapshot),
                evidence,
                coverage
        );

        boolean treeTruncated =
                Boolean.TRUE.equals(snapshot.tree().get("truncated"));

        boolean budgetExhausted =
                snapshot.blobBudgetExhausted();

        if (treeTruncated) {
            markPartial(coverage, "structure");
            markPartial(coverage, "codeAnalysis");
            markPartial(coverage, "dependencyAnalysis");
        }

        if (budgetExhausted) {
            markPartial(coverage, "codeAnalysis");
            markPartial(coverage, "dependencyAnalysis");
        }

        evidence.put("coverage", coverage);
        evidence.put("blobRetrievalStopReason",
                snapshot.blobRetrievalStopReason());
        evidence.put("blobRequestCount", snapshot.blobRequestCount());
        evidence.put(
                "blobBudgetExhausted",
                snapshot.blobBudgetExhausted()
        );

        evidence.put(
                "treeTruncated",
                Boolean.TRUE.equals(snapshot.tree().get("truncated"))
        );

        return evidence;
    }

    private void markPartial(
            Map<String, Object> coverage,
            String section) {

        if ("AVAILABLE".equals(coverage.get(section))) {
            coverage.put(section, "PARTIAL");
        }
    }

    private void collectSection(
            String name,
            Supplier<Map<String, Object>> supplier,
            Map<String, Object> evidence,
            Map<String, Object> coverage) {

        try {
            Map<String, Object> result = supplier.get();

            evidence.put(name, result);

            boolean partial =
                    Boolean.TRUE.equals(result.get("truncated"))
                    || (result.get("skippedFileCount") instanceof Number count
                        && count.longValue() > 0);

            coverage.put(name, partial ? "PARTIAL" : "AVAILABLE");

        } catch (ResponseStatusException | RestClientException ex) {
            evidence.put(name, Map.of());
            coverage.put(name, "UNAVAILABLE");
        }
    }
}
