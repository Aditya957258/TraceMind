package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RepositoryIntelligenceGroupingTest {

    @Test
    void groupsRepeatedFindingsWithoutChangingOriginalReport()
            throws Exception {

        var mapper = new ObjectMapper();
        Map<String, Object> report;

        try (var input = getClass().getResourceAsStream(
                "/fixtures/repository-intelligence.json")) {
            assertNotNull(input);
            report = mapper.readValue(input,
                    new tools.jackson.core.type.TypeReference<
                            Map<String, Object>>() {});
        }

        String original = mapper.writeValueAsString(report);

        var client = mock(AiAnalysisClient.class);

        when(client.isConfigured()).thenReturn(true);

        when(client.generateStructuredText(
                anyString(), anyString(),
                anyString(), anyMap()))
                .thenReturn("""
                        {"prioritizedEvidenceIds":["CODE-15"]}
                        """);

        var service = new AiRepositoryIntelligenceService(client);
        var result = service.analyze(report);

        var captor = ArgumentCaptor.forClass(String.class);

        verify(client).generateStructuredText(
                anyString(), captor.capture(),
                anyString(), anyMap());

        String payload = captor.getValue();
        List<?> candidates = mapper.readValue(payload, List.class);

        assertEquals(19, candidates.size());

        var fixture = candidates.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .filter(item -> "CODE-15".equals(
                        item.get("evidenceId")))
                .findFirst()
                .orElseThrow();

        assertEquals(4, fixture.get("occurrenceCount"));
        assertEquals("TEST_SOURCE", fixture.get("sourceContext"));

        assertFalse(payload.contains("CODE-16"));
        assertFalse(payload.contains("CODE-17"));
        assertFalse(payload.contains("CODE-18"));
        assertFalse(payload.contains("backend/src/"));

        assertEquals("COMPLETED", result.status());
        assertEquals(0, result.rejectedCount());
        assertEquals(original, mapper.writeValueAsString(report));
    }
}
