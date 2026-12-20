package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(
        named = "tracemind.ollama.live",
        matches = "true"
)
class OllamaLiveRegressionTest {

    private final String baseUrl =
            System.getenv().getOrDefault(
                    "OLLAMA_BASE_URL",
                    "http://localhost:11434"
            );

    private final String model =
            System.getenv().getOrDefault(
                    "OLLAMA_MODEL",
                    "qwen2.5-coder:7b"
            );

    private AiChangeRiskAnalysisService createService() {
        RestClient client = RestClient.builder()
                .baseUrl(baseUrl)
                .build();

        OllamaAnalysisClient ollama =
                new OllamaAnalysisClient(client, model, true);

        return new AiChangeRiskAnalysisService(
                ollama,
                new AiFindingEvidenceValidator()
        );
    }

    private GitHubPatchPreparationService.PreparedPatch patch(
            String file,
            String content
    ) {
        return new GitHubPatchPreparationService.PreparedPatch(
                file,
                "AVAILABLE",
                content,
                content,
                content.length()
        );
    }

    @Test
    void verifiesLiveOllamaModelAndEvidenceValidator() {

        AiChangeRiskAnalysisService service = createService();

        // CASE 1: Harmless mock fixture must be rejected.
        var negativePatch = patch(
                "src/test/java/com/example/ClientTest.java",
                """
                @@ -398,0 +399,8 @@
                +when(client.fetch()).thenReturn(
                +    "sensitive-upstream-response"
                +);
                +String requestId = "sensitive-request-id";
                +assertNotNull(requestId);
                +assertEquals("sensitive-upstream-response", client.fetch());
                """
        );

        var negative = service.analyze(List.of(negativePatch));

        System.out.println("\n========== NEGATIVE MOCK FIXTURE ==========");
        System.out.println("Status: " + negative.status());
        System.out.println("Accepted: " + negative.findings().size());
        System.out.println("Rejected: " + negative.rejectedFindingCount());
        System.out.println("Findings: " + negative.findings());

        assertTrue(
                negative.findings().isEmpty(),
                "Harmless mock fixture must not produce accepted findings"
        );

        assertTrue(
                negative.rejectedFindingCount() >= 1,
                "Expected the validator to reject the model's mock-fixture finding"
        );

        // CASE 2: Real production API-key logging must survive validation.
        var positivePatch = patch(
                "src/main/java/com/example/AuthService.java",
                """
                @@ -40,0 +41,2 @@
                +String apiKey = credentialStore.loadProductionApiKey();
                +logger.warn("Authentication failed; rejected credential={}", apiKey);
                """
        );

        var positive = service.analyze(List.of(positivePatch));

        System.out.println("\n========== POSITIVE API-KEY LOGGING ==========");
        System.out.println("Status: " + positive.status());
        System.out.println("Accepted: " + positive.findings().size());
        System.out.println("Rejected: " + positive.rejectedFindingCount());
        System.out.println("Findings: " + positive.findings());

        assertEquals(
                "COMPLETED",
                positive.status(),
                "Ollama analysis should complete"
        );

        assertEquals(
                1,
                positive.findings().size(),
                "Expected one accepted production API-key logging finding"
        );

        Map<String, Object> finding = positive.findings().get(0);

        assertEquals("SECURITY", finding.get("category"));
        assertEquals("HIGH", finding.get("severity"));

        Object evidenceObject = finding.get("evidence");
        assertInstanceOf(Map.class, evidenceObject);

        Map<?, ?> evidence = (Map<?, ?>) evidenceObject;

        assertEquals(
                42,
                ((Number) evidence.get("line")).intValue(),
                "Evidence must point to the actual logger.warn line"
        );

        System.out.println("\nLIVE OLLAMA REGRESSION: PASSED");
    }
}
