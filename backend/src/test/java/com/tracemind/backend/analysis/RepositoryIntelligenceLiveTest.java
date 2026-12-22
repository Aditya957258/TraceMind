package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

class RepositoryIntelligenceLiveTest {

    @Test
    @EnabledIfEnvironmentVariable(
            named = "TRACEMIND_LIVE_INTELLIGENCE",
            matches = "true")
    void prioritizesRepositoryEvidenceUsingLiveOllama() {

        var client = new OllamaClientConfiguration()
                .ollamaAnalysisClient(
                        "http://localhost:11434",
                        "qwen2.5-coder:7b");

        var service = new AiRepositoryIntelligenceService(client);

        var report = Map.<String, Object>of(
                "architecture", Map.of(
                        "topLevelFolders",
                        List.of("backend", "frontend"),
                        "detectedAreas",
                        List.of("Controllers", "Services", "Tests")),
                "technologyStack", Map.of(
                        "primaryLanguage", "Java",
                        "detectedTechnologies",
                        List.of("Java", "TypeScript", "React")),
                "repositoryHealth", Map.of(
                        "findingCount", 12,
                        "unresolvedImportCount", 3,
                        "dependencyCount", 42),
                "recommendations", List.of(
                        Map.of(
                                "evidenceId", "CODE-1",
                                "rule", "Possible hardcoded credential",
                                "severity", "HIGH"),
                        Map.of(
                                "evidenceId", "CODE-2",
                                "rule", "Long source file",
                                "severity", "LOW"))
        );

        var result = service.analyze(report);

        var allowed = Set.of(
                "CODE-1", "CODE-2",
                "OBS-ARCH-1", "OBS-ARCH-2",
                "OBS-TECH-1", "OBS-TECH-2",
                "OBS-HEALTH-1", "OBS-HEALTH-2",
                "OBS-HEALTH-3");

        System.out.println("AI status: " + result.status());
        System.out.println("Submitted: " + result.submittedEvidenceCount());
        System.out.println("Selected: " + result.prioritizedEvidenceIds());
        System.out.println("Rejected: " + result.rejectedCount());

        assertEquals("COMPLETED", result.status());
        assertEquals(9, result.submittedEvidenceCount());
        assertFalse(result.prioritizedEvidenceIds().isEmpty());
        assertTrue(result.prioritizedEvidenceIds().size() <= 5);
        assertTrue(allowed.containsAll(result.prioritizedEvidenceIds()));
        assertEquals(0, result.rejectedCount());
    }

    @Test
    @EnabledIfEnvironmentVariable(
            named = "TRACEMIND_LIVE_INTELLIGENCE",
            matches = "true")
    void prioritizesActualRepositoryEvidenceWithoutRepeatedFixtures()
            throws Exception {

        Map<String, Object> report;

        try (var input = getClass().getResourceAsStream(
                "/fixtures/repository-intelligence.json")) {

            assertNotNull(input, "Repository evidence fixture missing");

            report = new tools.jackson.databind.ObjectMapper()
                    .readValue(input,
                    new tools.jackson.core.type.TypeReference<
                            Map<String, Object>>() {});
        }

        var client = new OllamaClientConfiguration()
                .ollamaAnalysisClient(
                        "http://localhost:11434",
                        "qwen2.5-coder:7b");

        var service = new AiRepositoryIntelligenceService(client);
        var result = service.analyze(report);

        long fixtureSelections = result.prioritizedEvidenceIds()
                .stream()
                .filter(Set.of(
                        "CODE-15", "CODE-16",
                        "CODE-17", "CODE-18")::contains)
                .count();

        System.out.println("AI status: " + result.status());
        System.out.println("Submitted: " + result.submittedEvidenceCount());
        System.out.println("Selected: " + result.prioritizedEvidenceIds());
        System.out.println("Rejected: " + result.rejectedCount());
        System.out.println("Fixture selections: " + fixtureSelections);

        assertEquals("COMPLETED", result.status());
        assertTrue(result.submittedEvidenceCount() < 26);
        assertFalse(result.prioritizedEvidenceIds().isEmpty());
        assertTrue(result.prioritizedEvidenceIds().size() <= 5);
        assertTrue(fixtureSelections <= 1);
        assertEquals(0, result.rejectedCount());
    }
}
