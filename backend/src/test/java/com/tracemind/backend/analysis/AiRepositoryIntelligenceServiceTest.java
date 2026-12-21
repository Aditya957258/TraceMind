package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiRepositoryIntelligenceServiceTest {

    private final AiAnalysisClient client =
            mock(AiAnalysisClient.class);

    private final AiRepositoryIntelligenceService service =
            new AiRepositoryIntelligenceService(client);

    private Map<String, Object> report() {

        return Map.of("recommendations", List.of(
                Map.of(
                        "evidenceId", "CODE-1",
                        "rule", "Long source file",
                        "severity", "LOW",
                        "file", "private/path/App.java",
                        "action", "DO_NOT_SEND_THIS_TEXT"
                ),
                Map.of(
                        "evidenceId", "CODE-2",
                        "rule", "Possible hardcoded credential",
                        "severity", "HIGH"
                )
        ));
    }

    private void respond(String response) {

        when(client.isConfigured()).thenReturn(true);

        when(client.generateStructuredText(
                anyString(), anyString(), anyString(), anyMap()))
                .thenReturn(response);
    }

    @Test
    void acceptsExistingEvidenceIds() {

        respond("""
                {"prioritizedEvidenceIds":["CODE-2","CODE-1"]}
                """);

        var result = service.analyze(report());

        assertEquals("COMPLETED", result.status());

        assertEquals(
                List.of("CODE-2", "CODE-1"),
                result.prioritizedEvidenceIds());

        assertEquals(2, result.submittedEvidenceCount());
        assertEquals(0, result.rejectedCount());
    }

    @Test
    void rejectsUnknownAndDuplicateEvidence() {

        respond("""
                {"prioritizedEvidenceIds":
                    ["CODE-999","CODE-2","CODE-2"]}
                """);

        var result = service.analyze(report());

        assertEquals("PARTIAL", result.status());
        assertEquals(List.of("CODE-2"),
                result.prioritizedEvidenceIds());
        assertEquals(2, result.rejectedCount());
    }

    @Test
    void rejectsEntirelyUnsupportedSelections() {

        respond("""
                {"prioritizedEvidenceIds":["CODE-999"]}
                """);

        var result = service.analyze(report());

        assertEquals("REJECTED", result.status());
        assertTrue(result.prioritizedEvidenceIds().isEmpty());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void handlesMalformedResponses() {

        respond("invalid JSON");

        var result = service.analyze(report());

        assertEquals("FAILED", result.status());
        assertTrue(result.prioritizedEvidenceIds().isEmpty());
    }

    @Test
    void handlesProviderFailure() {

        when(client.isConfigured()).thenReturn(true);

        when(client.generateStructuredText(
                anyString(), anyString(), anyString(), anyMap()))
                .thenThrow(new IllegalStateException("Unavailable"));

        assertEquals("FAILED", service.analyze(report()).status());
    }

    @Test
    void skipsUnconfiguredProvider() {

        when(client.isConfigured()).thenReturn(false);

        assertEquals("DISABLED", service.analyze(report()).status());

        verify(client, never()).generateStructuredText(
                anyString(), anyString(), anyString(), anyMap());
    }

    @Test
    void skipsEmptyEvidence() {

        when(client.isConfigured()).thenReturn(true);

        assertEquals("NO_EVIDENCE",
                service.analyze(Map.of()).status());

        verify(client, never()).generateStructuredText(
                anyString(), anyString(), anyString(), anyMap());
    }

    @Test
    void submitsOnlyAllowlistedEvidenceFields() {

        respond("""
                {"prioritizedEvidenceIds":["CODE-1"]}
                """);

        service.analyze(report());

        ArgumentCaptor<String> input =
                ArgumentCaptor.forClass(String.class);

        verify(client).generateStructuredText(
                anyString(),
                input.capture(),
                eq("tracemind_repository_intelligence"),
                anyMap()
        );

        assertTrue(input.getValue().contains("CODE-1"));
        assertTrue(input.getValue().contains("Long source file"));

        assertFalse(input.getValue().contains("private/path"));
        assertFalse(input.getValue().contains("DO_NOT_SEND_THIS_TEXT"));
    }

    @Test
    void rejectsAdditionalResponseProperties() {

        respond("""
                {
                    "prioritizedEvidenceIds":["CODE-1"],
                    "riskScore":100
                }
                """);

        assertEquals("FAILED", service.analyze(report()).status());
    }

    @Test
    void limitsAcceptedSelections() {

        List<Map<String, Object>> recommendations =
                new ArrayList<>();

        for (int i = 1; i <= 6; i++) {
            recommendations.add(Map.of(
                    "evidenceId", "CODE-" + i,
                    "rule", "Debug output",
                    "severity", "LOW"
            ));
        }

        respond("""
                {"prioritizedEvidenceIds":
                    ["CODE-1","CODE-2","CODE-3",
                     "CODE-4","CODE-5","CODE-6"]}
                """);

        var result = service.analyze(
                Map.of("recommendations", recommendations));

        assertEquals(5, result.prioritizedEvidenceIds().size());
        assertEquals(1, result.rejectedCount());
        assertEquals("PARTIAL", result.status());
    }
}
