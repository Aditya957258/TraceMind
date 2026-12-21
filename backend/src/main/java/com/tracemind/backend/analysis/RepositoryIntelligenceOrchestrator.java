package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class RepositoryIntelligenceOrchestrator {

    private final RepositoryIntelligenceService deterministicService;
    private final AiRepositoryIntelligenceService aiService;

    public RepositoryIntelligenceOrchestrator(
            RepositoryIntelligenceService deterministicService,
            AiRepositoryIntelligenceService aiService) {

        this.deterministicService = deterministicService;
        this.aiService = aiService;
    }

    public Map<String, Object> analyze(
            String owner,
            String repo,
            String ref,
            boolean includeAi) {

        Map<String, Object> deterministic =
                deterministicService.analyze(owner, repo, ref);

        Map<String, Object> report =
                new LinkedHashMap<>(deterministic);

        AiRepositoryIntelligenceService.AnalysisResult ai;

        if (includeAi) {
            ai = aiService.analyze(deterministic);
        } else {
            ai = new AiRepositoryIntelligenceService.AnalysisResult(
                    "NOT_REQUESTED", List.of(), 0, 0
            );
        }

        List<Map<String, Object>> priorities =
                resolvePriorities(
                        deterministic,
                        ai.prioritizedEvidenceIds()
                );

        List<Map<String, Object>> highlights =
                RepositoryObservationCatalog.select(
                        deterministic, ai.prioritizedEvidenceIds());

        Map<String, Object> aiInsights = new LinkedHashMap<>();

        aiInsights.put("status", ai.status());
        aiInsights.put("submittedEvidenceCount",
                ai.submittedEvidenceCount());
        aiInsights.put("rejectedCount", ai.rejectedCount());
        aiInsights.put("acceptedCount",
                priorities.size() + highlights.size());

        aiInsights.put("highlightedObservations", highlights);
        aiInsights.put("prioritizedRecommendations", priorities);

        aiInsights.put("interpretation",
                "AI selects existing observations and recommendations. "
                + "It does not establish new defects or modify "
                + "deterministic risk metrics.");

        report.put("aiInsights", aiInsights);

        report.put("analysisMode",
                priorities.isEmpty() && highlights.isEmpty()
                        ? "DETERMINISTIC"
                        : "AI_ASSISTED");

        return report;
    }

    private List<Map<String, Object>> resolvePriorities(
            Map<String, Object> report,
            List<String> ids) {

        Map<String, Map<?, ?>> evidence =
                new LinkedHashMap<>();

        if (report.get("recommendations")
                instanceof List<?> recommendations) {

            for (Object item : recommendations) {
                if (item instanceof Map<?, ?> recommendation
                        && recommendation.get("evidenceId")
                                instanceof String id) {

                    evidence.putIfAbsent(id, recommendation);
                }
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();

        for (String id : ids) {

            Map<?, ?> original = evidence.remove(id);

            if (original == null || result.size() >= 5) {
                continue;
            }

            Map<String, Object> recommendation =
                    new LinkedHashMap<>();

            for (String key : List.of(
                    "evidenceId", "file", "line",
                    "severity", "rule", "action")) {

                recommendation.put(key, original.get(key));
            }

            recommendation.put("priority", result.size() + 1);
            recommendation.put("source", "AI_PRIORITIZED");

            result.add(recommendation);
        }

        return List.copyOf(result);
    }
}
