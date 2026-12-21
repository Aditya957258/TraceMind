package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RepositoryObservationCatalogTest {

    private Map<String, Object> report() {
        return Map.of(
                "architecture", Map.of(
                        "topLevelFolders",
                        List.of("backend", "frontend")),
                "technologyStack", Map.of(
                        "detectedTechnologies",
                        List.of("Java", "TypeScript")),
                "repositoryHealth", Map.of(
                        "findingCount", 3)
        );
    }

    @Test
    void createsEvidenceBackedObservations() {
        var observations =
                RepositoryObservationCatalog.build(report());

        assertEquals(3, observations.size());

        assertEquals(
                List.of("backend", "frontend"),
                observations.getFirst().get("evidence"));
    }

    @Test
    void doesNotInventMissingEvidence() {
        assertTrue(
                RepositoryObservationCatalog.build(Map.of()).isEmpty());
    }

    @Test
    void rejectsUnknownAndDuplicateObservationIds() {
        var selected = RepositoryObservationCatalog.select(
                report(),
                List.of("OBS-UNKNOWN", "OBS-ARCH-1", "OBS-ARCH-1"));

        assertEquals(1, selected.size());
        assertEquals("OBS-ARCH-1",
                selected.getFirst().get("evidenceId"));
    }

    @Test
    void supportsAiSelectionWithoutCodeFindings() {

        var client = mock(AiAnalysisClient.class);

        when(client.isConfigured()).thenReturn(true);

        when(client.generateStructuredText(
                anyString(), anyString(), anyString(), anyMap()))
                .thenReturn("""
                        {"prioritizedEvidenceIds":["OBS-ARCH-1"]}
                        """);

        var service = new AiRepositoryIntelligenceService(client);
        var result = service.analyze(report());

        assertEquals("COMPLETED", result.status());

        assertEquals(
                List.of("OBS-ARCH-1"),
                result.prioritizedEvidenceIds());
    }

    @Test
    void providerConfigurationFailureFallsBack() {

        var client = mock(AiAnalysisClient.class);

        when(client.isConfigured())
                .thenThrow(new IllegalStateException());

        var service = new AiRepositoryIntelligenceService(client);

        assertEquals("FAILED", service.analyze(report()).status());
    }

    @org.junit.jupiter.api.Test
    void sendsBoundedNumericalContextWithoutRepositoryText() {

        var client = org.mockito.Mockito.mock(AiAnalysisClient.class);

        org.mockito.Mockito.when(client.isConfigured())
                .thenReturn(true);

        org.mockito.Mockito.when(client.generateStructuredText(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyMap()))
                .thenReturn("""
                        {"prioritizedEvidenceIds":["OBS-HEALTH-1"]}
                        """);

        var report = java.util.Map.<String, Object>of(
                "architecture", java.util.Map.of(
                        "topLevelFolders", java.util.List.of(
                                "backend", "DO_NOT_SEND_PRIVATE_PATH")),
                "repositoryHealth", java.util.Map.of(
                        "findingCount", 2_000_000,
                        "unresolvedImportCount", 7,
                        "dependencyCount", 42)
        );

        var service = new AiRepositoryIntelligenceService(client);
        var result = service.analyze(report);

        var captor = org.mockito.ArgumentCaptor.forClass(String.class);

        org.mockito.Mockito.verify(client).generateStructuredText(
                org.mockito.ArgumentMatchers.anyString(),
                captor.capture(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyMap());

        String input = captor.getValue();

        org.junit.jupiter.api.Assertions.assertTrue(
                input.contains("\"indicatorCount\":2"));

        org.junit.jupiter.api.Assertions.assertTrue(
                input.contains("\"metricValue\":1000000"));

        org.junit.jupiter.api.Assertions.assertTrue(
                input.contains("\"metricValue\":7"));

        org.junit.jupiter.api.Assertions.assertTrue(
                input.contains("\"metricValue\":42"));

        org.junit.jupiter.api.Assertions.assertFalse(
                input.contains("DO_NOT_SEND_PRIVATE_PATH"));

        org.junit.jupiter.api.Assertions.assertEquals(
                "COMPLETED", result.status());
    }
}
