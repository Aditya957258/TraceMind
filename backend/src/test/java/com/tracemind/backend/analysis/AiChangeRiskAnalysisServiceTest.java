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

    private String responseWithFinding(int line, String quote) {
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
                      "confidence": 0.9,
                      "evidence": {
                        "line": %d,
                        "quote": "%s"
                      }
                    }
                  ]
                }
                """.formatted(line, escapedQuote);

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
