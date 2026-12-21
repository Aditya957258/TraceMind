package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RepositoryIntelligenceOrchestratorTest {

    private final RepositoryIntelligenceService deterministic =
            mock(RepositoryIntelligenceService.class);

    private final AiRepositoryIntelligenceService ai =
            mock(AiRepositoryIntelligenceService.class);

    private final RepositoryIntelligenceOrchestrator service =
            new RepositoryIntelligenceOrchestrator(
                    deterministic, ai
            );

    private Map<String, Object> report() {

        return Map.of(
                "repository", "example/project",
                "analysisMode", "DETERMINISTIC",
                "repositoryHealth", Map.of(
                        "riskScore", 10,
                        "riskLevel", "LOW"
                ),
                "recommendations", List.of(
                        Map.of(
                                "evidenceId", "CODE-1",
                                "file", "src/App.java",
                                "line", 1,
                                "severity", "LOW",
                                "rule", "Long source file",
                                "action", "Review responsibilities."
                        ),
                        Map.of(
                                "evidenceId", "CODE-2",
                                "file", "src/App.java",
                                "line", 10,
                                "severity", "HIGH",
                                "rule", "Possible hardcoded credential",
                                "action", "Verify the credential."
                        )
                )
        );
    }

    private void prepareReport() {

        when(deterministic.analyze(
                "example", "project", null))
                .thenReturn(report());
    }

    @Test
    void integratesValidatedAiPriorities() {

        prepareReport();

        when(ai.analyze(anyMap())).thenReturn(
                new AiRepositoryIntelligenceService.AnalysisResult(
                        "COMPLETED",
                        List.of("CODE-2", "CODE-1"),
                        2, 0
                )
        );

        var result = service.analyze(
                "example", "project", null, true);

        assertEquals("AI_ASSISTED", result.get("analysisMode"));

        var insights = (Map<?, ?>) result.get("aiInsights");
        var priorities = (List<?>)
                insights.get("prioritizedRecommendations");

        assertEquals(2, insights.get("acceptedCount"));

        var first = (Map<?, ?>) priorities.get(0);

        assertEquals("CODE-2", first.get("evidenceId"));
        assertEquals(1, first.get("priority"));
        assertEquals("Verify the credential.", first.get("action"));

        assertEquals(
                report().get("repositoryHealth"),
                result.get("repositoryHealth"));

        assertEquals(
                report().get("recommendations"),
                result.get("recommendations"));

        verify(deterministic, times(1))
                .analyze("example", "project", null);
    }

    @Test
    void preservesDeterministicReportOnAiFailure() {

        prepareReport();

        when(ai.analyze(anyMap())).thenReturn(
                new AiRepositoryIntelligenceService.AnalysisResult(
                        "FAILED", List.of(), 2, 0
                )
        );

        var result = service.analyze(
                "example", "project", null, true);

        assertEquals("DETERMINISTIC", result.get("analysisMode"));

        var insights = (Map<?, ?>) result.get("aiInsights");

        assertEquals("FAILED", insights.get("status"));
        assertEquals(0, insights.get("acceptedCount"));

        assertEquals(
                report().get("repositoryHealth"),
                result.get("repositoryHealth"));
    }

    @Test
    void supportsDeterministicOnlyRequests() {

        prepareReport();

        var result = service.analyze(
                "example", "project", null, false);

        assertEquals("DETERMINISTIC", result.get("analysisMode"));

        var insights = (Map<?, ?>) result.get("aiInsights");

        assertEquals("NOT_REQUESTED", insights.get("status"));

        verifyNoInteractions(ai);
    }

    @Test
    void rejectsUnsupportedAndDuplicateReferencesAgain() {

        prepareReport();

        when(ai.analyze(anyMap())).thenReturn(
                new AiRepositoryIntelligenceService.AnalysisResult(
                        "PARTIAL",
                        List.of("CODE-999", "CODE-2", "CODE-2"),
                        2, 1
                )
        );

        var result = service.analyze(
                "example", "project", null, true);

        var insights = (Map<?, ?>) result.get("aiInsights");
        var priorities = (List<?>)
                insights.get("prioritizedRecommendations");

        assertEquals(1, priorities.size());

        assertEquals("CODE-2",
                ((Map<?, ?>) priorities.get(0)).get("evidenceId"));
    }

    @Test
    void doesNotMutateOriginalReport() {

        var original = report();

        when(deterministic.analyze(
                "example", "project", null))
                .thenReturn(original);

        service.analyze("example", "project", null, false);

        assertFalse(original.containsKey("aiInsights"));

        assertEquals(
                "DETERMINISTIC",
                original.get("analysisMode"));
    }
}
