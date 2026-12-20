package com.tracemind.backend.analysis;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AiChangeRiskAnalysisServiceTest {

    private record Fixture(
            AiChangeRiskAnalysisService service,
            MockRestServiceServer server
    ) {}

    private Fixture createFixture(boolean configured) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://api.openai.com/v1");

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        OpenAIAnalysisClient client = new OpenAIAnalysisClient(
                builder.build(),
                "test-model",
                configured
        );

        return new Fixture(
                new AiChangeRiskAnalysisService(
                        client,
                        new AiFindingEvidenceValidator()
                ),
                server
        );
    }

    private GitHubPatchPreparationService.PreparedPatch patch(
            String original,
            String sanitized
    ) {
        return new GitHubPatchPreparationService.PreparedPatch(
                "src/App.java",
                "AVAILABLE",
                original,
                sanitized,
                sanitized.length()
        );
    }

    private Fixture createOllamaFixture() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://localhost:11434");

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        OllamaAnalysisClient client = new OllamaAnalysisClient(
                builder.build(),
                "qwen2.5-coder:7b",
                true
        );

        return new Fixture(
                new AiChangeRiskAnalysisService(
                        client,
                        new AiFindingEvidenceValidator()
                ),
                server
        );
    }

    private String ollamaResponseWithConfidence(int line, String confidence) {
        String findingJson = """
                {
                  "findings": [
                    {
                      "file": "src/App.java",
                      "category": "VALIDATION",
                      "severity": "HIGH",
                      "rule": "Missing input validation",
                      "explanation": "The added code uses input without validation.",
                      "recommendation": "Validate the input before processing.",
                      "confidence": %s,
                      "evidence": {
                        "line": %d,
                        "quote": "validateInput();"
                      }
                    }
                  ]
                }
                """.formatted(confidence, line);

        String escaped = findingJson
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n");

        return """
                {
                  "message": {
                    "role": "assistant",
                    "content": "%s"
                  },
                  "done": true
                }
                """.formatted(escaped);
    }

    private String responseWithFinding(int line, String quote) {
        return responseWithConfidence(line, "0.9", quote);
    }

    private String responseWithConfidence(int line, String confidence) {
        return responseWithConfidence(line, confidence, "validateInput();");
    }

    private String responseWithConfidence(
            int line,
            String confidence,
            String quote) {
        String escapedQuote = quote
                .replace("\\", "\\\\")
                .replace("\"", "\\\"");

        String findingJson = """
                {
                  "findings": [
                    {
                      "file": "src/App.java",
                      "category": "VALIDATION",
                      "severity": "HIGH",
                      "rule": "Missing input validation",
                      "explanation": "The added code uses input without validation.",
                      "recommendation": "Validate the input before processing.",
                      "confidence": %s,
                      "evidence": {
                        "line": %d,
                        "quote": "%s"
                      }
                    }
                  ]
                }
                """.formatted(confidence, line, escapedQuote);

        String escaped = findingJson
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n");

        return """
                {
                  "status": "completed",
                  "output": [
                    {
                      "type": "message",
                      "content": [
                        {
                          "type": "output_text",
                          "text": "%s"
                        }
                      ]
                    }
                  ]
                }
                """.formatted(escaped);
    }

    @Test
    void returnsDisabledWithoutMakingAnApiRequest() {
        Fixture fixture = createFixture(false);

        var result = fixture.service().analyze(List.of(
                patch(
                        "@@ -1 +1 @@\n-old();\n+new();",
                        "@@ -1 +1 @@\n-old();\n+new();"
                )
        ));

        assertEquals("DISABLED", result.status());
        assertTrue(result.findings().isEmpty());
        assertEquals(0, result.rejectedFindingCount());

        fixture.server().verify();
    }

    @Test
    void acceptsFindingOnlyWhenEvidenceMatchesAnAddedLine() {
        Fixture fixture = createFixture(true);

        fixture.server()
                .expect(requestTo("https://api.openai.com/v1/responses"))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString("validateInput();")
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString(
                                "specific, technically credible defect or regression"
                        )
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString(
                                "TEST FIXTURE RULES (MANDATORY)"
                        )
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString(
                                "Placeholder values such as"
                        )
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString(
                                "A finding in test code is allowed only"
                        )
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString(
                                "concrete path by which"
                        )
                ))
                .andRespond(withSuccess(
                        responseWithFinding(2, "validateInput();"),
                        MediaType.APPLICATION_JSON
                ));

        String diff = """
                @@ -1 +1,2 @@
                 existing();
                +validateInput();
                """;

        var result = fixture.service().analyze(List.of(
                patch(diff, diff)
        ));

        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.findings().size());
        assertEquals(0, result.rejectedFindingCount());
        assertEquals("AI", result.findings().get(0).get("source"));
        assertEquals("HIGH", result.findings().get(0).get("severity"));
        assertEquals(2, result.findings().get(0).get("line"));

        fixture.server().verify();
    }

    @Test
    void retriesOllamaOnceWhenConfidenceIsOutsideTheAllowedRange() {
        Fixture fixture = createOllamaFixture();

        fixture.server()
                .expect(requestTo("http://localhost:11434/api/chat"))
                .andRespond(withSuccess(
                        ollamaResponseWithConfidence(2, "85"),
                        MediaType.APPLICATION_JSON
                ));

        fixture.server()
                .expect(requestTo("http://localhost:11434/api/chat"))
                .andRespond(withSuccess(
                        ollamaResponseWithConfidence(2, "0.85"),
                        MediaType.APPLICATION_JSON
                ));

        String diff = """
                @@ -1 +1,2 @@
                 existing();
                +validateInput();
                """;

        var result = fixture.service().analyze(List.of(
                patch(diff, diff)
        ));

        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.findings().size());
        assertEquals(0, result.rejectedFindingCount());
        assertEquals(0.85, result.findings().get(0).get("confidence"));
        assertEquals(2, result.findings().get(0).get("line"));

        fixture.server().verify();
    }

    @Test
    void doesNotRetryOpenAiWhenConfidenceIsOutsideTheAllowedRange() {
        Fixture fixture = createFixture(true);

        fixture.server()
                .expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withSuccess(
                        responseWithConfidence(2, "85"),
                        MediaType.APPLICATION_JSON
                ));

        String diff = """
                @@ -1 +1,2 @@
                 existing();
                +validateInput();
                """;

        var result = fixture.service().analyze(List.of(
                patch(diff, diff)
        ));

        assertEquals("COMPLETED", result.status());
        assertTrue(result.findings().isEmpty());
        assertEquals(1, result.rejectedFindingCount());

        fixture.server().verify();
    }

    @Test
    void rejectsFindingWhoseEvidenceDoesNotMatchAnAddedLine() {
        Fixture fixture = createFixture(true);

        fixture.server()
                .expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withSuccess(
                        responseWithFinding(2, "deletedCall();"),
                        MediaType.APPLICATION_JSON
                ));

        String diff = """
                @@ -1 +1,2 @@
                -deletedCall();
                +safeCall();
                """;

        var result = fixture.service().analyze(List.of(
                patch(diff, diff)
        ));

        assertEquals("COMPLETED", result.status());
        assertTrue(result.findings().isEmpty());
        assertEquals(1, result.rejectedFindingCount());

        fixture.server().verify();
    }

    @Test
    void sendsSanitizedPatchInsteadOfOriginalSecretBearingPatch() {
        Fixture fixture = createFixture(true);

        fixture.server()
                .expect(requestTo("https://api.openai.com/v1/responses"))
                .andExpect(content().string(
                        org.hamcrest.Matchers.containsString("[REDACTED]")
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.containsString(
                                        "private-secret-value"
                                )
                        )
                ))
                .andRespond(withSuccess("""
                        {
                          "status": "completed",
                          "output": [
                            {
                              "type": "message",
                              "content": [
                                {
                                  "type": "output_text",
                                  "text": "{\\"findings\\":[]}"
                                }
                              ]
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        String original = """
                @@ -1 +1 @@
                -old();
                +api_key = "private-secret-value";
                """;

        String sanitized = """
                @@ -1 +1 @@
                -old();
                +api_key = "[REDACTED]";
                """;

        var result = fixture.service().analyze(List.of(
                patch(original, sanitized)
        ));

        assertEquals("COMPLETED", result.status());
        assertTrue(result.findings().isEmpty());

        fixture.server().verify();
    }


    @Test
    void validatesEvidenceAgainstSanitizedPatchAndNeverReturnsOriginalSecret() {
        Fixture fixture = createFixture(true);

        fixture.server()
                .expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withSuccess(
                        responseWithFinding(
                                1,
                                "api_key = \"[REDACTED]\";"
                        ),
                        MediaType.APPLICATION_JSON
                ));

        String original = """
                @@ -1 +1 @@
                -old();
                +api_key = "private-secret-value";
                """;

        String sanitized = """
                @@ -1 +1 @@
                -old();
                +api_key = "[REDACTED]";
                """;

        var result = fixture.service().analyze(List.of(
                patch(original, sanitized)
        ));

        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.findings().size());
        assertFalse(result.toString().contains("private-secret-value"));
        assertFalse(result.findings().get(0).toString()
                .contains("private-secret-value"));
        assertEquals(
                "api_key = \"[REDACTED]\";",
                ((java.util.Map<?, ?>) result.findings().get(0).get("evidence"))
                        .get("quote")
        );

        fixture.server().verify();
    }

    @Test
    void returnsFailedWithoutThrowingWhenProviderRequestFails() {
        Fixture fixture = createFixture(true);

        fixture.server()
                .expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withServerError());

        String diff = "@@ -1 +1 @@\n-old();\n+new();";

        var result = fixture.service().analyze(List.of(
                patch(diff, diff)
        ));

        assertEquals("FAILED", result.status());
        assertTrue(result.findings().isEmpty());

        fixture.server().verify();
    }

    @Test
    void skipsPatchesThatWouldExceedTheInputLimit() {
        Fixture fixture = createFixture(true);

        var oversized = patch(
                "original",
                "x".repeat(130_001)
        );

        var result = fixture.service().analyze(List.of(oversized));

        assertEquals("NO_PATCHES", result.status());
        assertTrue(result.findings().isEmpty());

        fixture.server().verify();
    }

    @Test
    void returnsNoPatchesWhenNoEligiblePatchIsProvided() {
        Fixture fixture = createFixture(true);

        var missing = new GitHubPatchPreparationService.PreparedPatch(
                "src/App.java",
                "MISSING",
                null,
                null,
                0
        );

        var result = fixture.service().analyze(List.of(missing));

        assertEquals("NO_PATCHES", result.status());
        assertTrue(result.findings().isEmpty());

        fixture.server().verify();
    }
}
