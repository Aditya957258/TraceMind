package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AiPullRequestReviewerServiceTest {

    @Test
    void acceptsValidEvidenceInModelPriorityOrder() {
        var client = new StubClient("""
                {"prioritizedEvidenceIds":["TEST-1","RISK-1"]}
                """);

        var result = service(client).analyze(evidence());

        assertEquals("COMPLETED", result.status());
        assertEquals(
                List.of("TEST-1", "RISK-1"),
                result.prioritizedEvidenceIds());
        assertEquals(3, result.submittedEvidenceCount());
        assertEquals(0, result.rejectedCount());
    }

    @Test
    void rejectsUnknownEvidence() {
        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":["RISK-999"]}
                """)).analyze(evidence());

        assertEquals("REJECTED", result.status());
        assertTrue(result.prioritizedEvidenceIds().isEmpty());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void rejectsDuplicateEvidence() {
        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":["RISK-1","RISK-1"]}
                """)).analyze(evidence());

        assertEquals("PARTIAL", result.status());
        assertEquals(List.of("RISK-1"),
                result.prioritizedEvidenceIds());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void preservesValidSelectionsAlongsideInvalidOnes() {
        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":[
                    "RISK-1","UNKNOWN-1",42,"TEST-1"
                ]}
                """)).analyze(evidence());

        assertEquals("PARTIAL", result.status());
        assertEquals(List.of("RISK-1", "TEST-1"),
                result.prioritizedEvidenceIds());
        assertEquals(2, result.rejectedCount());
    }

    @Test
    void rejectsUnexpectedResponseProperties() {
        var result = service(new StubClient("""
                {
                    "prioritizedEvidenceIds":["RISK-1"],
                    "safeToMerge":true
                }
                """)).analyze(evidence());

        assertEquals("FAILED", result.status());
        assertTrue(result.prioritizedEvidenceIds().isEmpty());
    }

    @Test
    void handlesMalformedJson() {
        var result = service(
                new StubClient("not valid JSON")
        ).analyze(evidence());

        assertEquals("FAILED", result.status());
        assertTrue(result.prioritizedEvidenceIds().isEmpty());
    }

    @Test
    void rejectsOversizedResponse() {
        var result = service(
                new StubClient("x".repeat(16_001))
        ).analyze(evidence());

        assertEquals("FAILED", result.status());
    }

    @Test
    void handlesDisabledProviderWithoutCallingIt() {
        var client = new StubClient("");
        client.configured = false;

        var result = service(client).analyze(evidence());

        assertEquals("DISABLED", result.status());
        assertEquals(0, client.calls);
    }

    @Test
    void handlesEmptyEvidenceWithoutCallingProvider() {
        var client = new StubClient("");

        var result = service(client).analyze(List.of());

        assertEquals("NO_EVIDENCE", result.status());
        assertEquals(0, client.calls);
    }

    @Test
    void handlesProviderFailure() {
        var client = new StubClient("");
        client.fail = true;

        var result = service(client).analyze(evidence());

        assertEquals("FAILED", result.status());
        assertEquals(3, result.submittedEvidenceCount());
        assertTrue(result.prioritizedEvidenceIds().isEmpty());
    }

    @Test
    void limitsSubmittedCandidates() {
        var candidates = IntStream.rangeClosed(1, 40)
                .mapToObj(i -> candidate(
                        "RISK-" + i,
                        "RISK_FINDING",
                        "HIGH"))
                .toList();

        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":["RISK-30","RISK-31"]}
                """)).analyze(candidates);

        assertEquals(30, result.submittedEvidenceCount());
        assertEquals("PARTIAL", result.status());
        assertEquals(List.of("RISK-30"),
                result.prioritizedEvidenceIds());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void reservesCapacityForEveryEvidenceCategory() {

        List<Map<String, Object>> candidates =
                new java.util.ArrayList<>();

        for (int i = 1; i <= 40; i++) {
            candidates.add(candidate(
                    "RISK-" + i,
                    "RISK_FINDING", "HIGH"));
        }

        for (int i = 1; i <= 5; i++) {
            candidates.add(candidate(
                    "COVERAGE-" + i,
                    "COVERAGE_LIMITATION", "REVIEW"));
        }

        for (int i = 1; i <= 10; i++) {
            candidates.add(candidate(
                    "IMPACT-" + i,
                    "DEPENDENCY_IMPACT", "REVIEW"));

            candidates.add(candidate(
                    "TEST-" + i,
                    "TEST_RECOMMENDATION", "REVIEW"));
        }

        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":[
                    "RISK-12","COVERAGE-5",
                    "IMPACT-6","TEST-7",
                    "RISK-13","IMPACT-7","TEST-8"
                ]}
                """)).analyze(candidates);

        assertEquals(30, result.submittedEvidenceCount());
        assertEquals("PARTIAL", result.status());

        assertEquals(List.of(
                "RISK-12", "COVERAGE-5",
                "IMPACT-6", "TEST-7"),
                result.prioritizedEvidenceIds());

        assertEquals(3, result.rejectedCount());
    }

    @Test
    void redistributesUnusedCategoryCapacity() {

        List<Map<String, Object>> candidates =
                new java.util.ArrayList<>();

        for (int i = 1; i <= 40; i++) {
            candidates.add(candidate(
                    "RISK-" + i,
                    "RISK_FINDING", "HIGH"));
        }

        candidates.add(candidate(
                "TEST-1",
                "TEST_RECOMMENDATION", "REVIEW"));

        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":[
                    "RISK-29","TEST-1","RISK-30"
                ]}
                """)).analyze(candidates);

        assertEquals(30, result.submittedEvidenceCount());

        assertEquals(List.of("RISK-29", "TEST-1"),
                result.prioritizedEvidenceIds());

        assertEquals(1, result.rejectedCount());
    }

    @Test
    void limitsAcceptedSelections() {
        var candidates = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> candidate(
                        "RISK-" + i,
                        "RISK_FINDING",
                        "HIGH"))
                .toList();

        var result = service(new StubClient("""
                {"prioritizedEvidenceIds":[
                    "RISK-1","RISK-2","RISK-3","RISK-4",
                    "RISK-5","RISK-6","RISK-7","RISK-8",
                    "RISK-9","RISK-10"
                ]}
                """)).analyze(candidates);

        assertEquals("PARTIAL", result.status());
        assertEquals(8,
                result.prioritizedEvidenceIds().size());
        assertEquals(2, result.rejectedCount());
    }

    @Test
    void excludesRawRepositoryContentFromAiInput() {
        var client = new StubClient("""
                {"prioritizedEvidenceIds":["RISK-1"]}
                """);

        var result = service(client).analyze(List.of(
                Map.of(
                    "evidenceId", "RISK-1",
                    "category", "RISK_FINDING",
                    "severity", "HIGH",
                    "file", "PRIVATE_PATH_MARKER.java",
                    "patch", "RAW_PATCH_MARKER",
                    "explanation", "UNTRUSTED_INSTRUCTION_MARKER",
                    "affectedFileCount", 5
                )
        ));

        assertEquals("COMPLETED", result.status());

        assertFalse(client.input.contains("PRIVATE_PATH_MARKER"));
        assertFalse(client.input.contains("RAW_PATCH_MARKER"));
        assertFalse(client.input.contains(
                "UNTRUSTED_INSTRUCTION_MARKER"));

        assertTrue(client.input.contains("RISK-1"));
        assertTrue(client.input.contains("affectedFileCount"));
    }

    @Test
    void excludesInvalidCandidateMetadata() {
        var client = new StubClient("");

        var result = service(client).analyze(List.of(
                candidate("INVALID-1", "RISK_FINDING", "HIGH"),
                candidate("RISK-1", "UNKNOWN_CATEGORY", "HIGH"),
                candidate("RISK-2", "RISK_FINDING", "UNKNOWN")
        ));

        assertEquals("NO_EVIDENCE", result.status());
        assertEquals(0, client.calls);
    }

    @Test
    void deduplicatesSubmittedEvidence() {
        var client = new StubClient("""
                {"prioritizedEvidenceIds":["RISK-1"]}
                """);

        var entry = candidate(
                "RISK-1", "RISK_FINDING", "HIGH");

        var result = service(client).analyze(
                List.of(entry, entry));

        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.submittedEvidenceCount());
    }

    private AiPullRequestReviewerService service(
            StubClient client) {
        return new AiPullRequestReviewerService(client);
    }

    private List<Map<String, Object>> evidence() {
        return List.of(
                candidate("RISK-1", "RISK_FINDING", "HIGH"),
                candidate("TEST-1", "TEST_RECOMMENDATION", "REVIEW"),
                candidate("COVERAGE-1",
                        "COVERAGE_LIMITATION", "REVIEW")
        );
    }

    private Map<String, Object> candidate(
            String id, String category, String severity) {

        return Map.of(
                "evidenceId", id,
                "category", category,
                "severity", severity
        );
    }

    private static final class StubClient
            implements AiAnalysisClient {

        private final String response;
        private boolean configured = true;
        private boolean fail;
        private int calls;
        private String input;

        private StubClient(String response) {
            this.response = response;
        }

        @Override
        public boolean isConfigured() {
            return configured;
        }

        @Override
        public String generateStructuredText(
                String instructions,
                String input,
                String schemaName,
                Map<String, Object> schema) {

            calls++;
            this.input = input;

            if (fail) {
                throw new IllegalStateException(
                        "Simulated provider failure");
            }

            return response;
        }
    }
}
