package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiFindingEvidenceValidatorTest {

    private final AiFindingEvidenceValidator validator =
            new AiFindingEvidenceValidator();

    private GitHubPatchPreparationService.PreparedPatch patch(
            String path,
            String content) {
        return new GitHubPatchPreparationService.PreparedPatch(
                path,
                "AVAILABLE",
                content,
                content,
                content.length()
        );
    }

    private Map<String, Object> finding(
            String file,
            int line,
            String quote) {
        return Map.of(
                "file", file,
                "category", "VALIDATION",
                "severity", "MEDIUM",
                "rule", "Missing input validation",
                "explanation", "The changed code accepts unchecked input.",
                "recommendation", "Validate the input before processing.",
                "confidence", 0.85,
                "evidence", Map.of(
                        "line", line,
                        "quote", quote
                )
        );
    }

    @Test
    void rejectsSubjectiveUnnecessaryMockFindingInTestFixture() {
        var raw = new java.util.HashMap<String, Object>(
                finding(
                        "src/test/java/example/GitHubClientTest.java",
                        399,
                        "withStatus"
                )
        );
        raw.put("category", "TEST_COVERAGE");
        raw.put("rule", "Unnecessary Mock Response");
        raw.put("explanation",
                "The mock response contains sensitive-looking text but is test-only.");
        raw.put("recommendation", "Remove it if not needed.");

        var result = validator.validate(
                List.of(patch(
                        "src/test/java/example/GitHubClientTest.java",
                        "@@ -398,0 +399,2 @@\n"
                                + "+.andRespond(withStatus(HttpStatus.NOT_FOUND)\n"
                                + "+    .body(\"sensitive-upstream-response\");"
                )),
                List.of(raw)
        );

        assertTrue(result.findings().isEmpty());
        assertEquals(1, result.rejectedCount());
        assertEquals(
                1,
                result.rejectionReasons().get(
                        "UNSUPPORTED_TEST_FIXTURE_QUALITY_CLAIM"
                )
        );
    }

    @Test
    void keepsConcreteCiFailureFindingForMockFixtureEligible() {
        var raw = new java.util.HashMap<String, Object>(
                finding(
                        "src/test/java/example/GitHubClientTest.java",
                        399,
                        "withStatus"
                )
        );
        raw.put("category", "TEST_COVERAGE");
        raw.put("rule", "Broken Mock Response Causes CI Failure");
        raw.put("explanation",
                "The incorrect mock response causes the integration test to fail in CI.");
        raw.put("recommendation",
                "Correct the mock response to match the API contract.");

        var result = validator.validate(
                List.of(patch(
                        "src/test/java/example/GitHubClientTest.java",
                        "@@ -398,0 +399 @@\n"
                                + "+.andRespond(withStatus(HttpStatus.NOT_FOUND));"
                )),
                List.of(raw)
        );

        assertEquals(1, result.findings().size());
        assertEquals(0, result.rejectedCount());
    }

    @Test
    void acceptsEvidenceFromAnExactAddedLine() {
        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1,2 +1,3 @@\n"
                                + " context\n"
                                + "+String value = request.getParameter();\n"
                                + " unchanged"
                )),
                List.of(finding(
                        "src/App.java",
                        2,
                        "request.getParameter()"
                ))
        );

        assertEquals(1, result.findings().size());
        assertEquals(0, result.rejectedCount());
        assertEquals(2, result.findings().get(0).line());
    }

    @Test
    void rejectsEvidenceFromDeletedLines() {
        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1 +1,0 @@\n-oldSensitiveCall();"
                )),
                List.of(finding(
                        "src/App.java",
                        1,
                        "oldSensitiveCall()"
                ))
        );

        assertEquals(0, result.findings().size());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void rejectsEvidenceFromUnchangedContextLines() {
        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1,2 +1,2 @@\n contextOnly();\n+newCode();"
                )),
                List.of(finding(
                        "src/App.java",
                        1,
                        "contextOnly()"
                ))
        );

        assertEquals(0, result.findings().size());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void rejectsIncorrectLineNumbersAndUsesPatchEvidenceInsteadOfModelQuote() {
        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1 +10 @@\n+validate(input);"
                )),
                List.of(
                        finding("src/App.java", 9, "validate(input)"),
                        finding("src/App.java", 10, "execute(input)")
                )
        );

        assertEquals(1, result.findings().size());
        assertEquals(1, result.rejectedCount());
        assertEquals(
                "validate(input);",
                result.findings().get(0).evidence()
        );
    }

    @Test
    void rejectsUnknownFilesCategoriesAndSeverities() {
        var unknownFile = finding(
                "src/Other.java", 2, "validate(input)"
        );

        var unknownCategory = finding(
                "src/App.java", 2, "validate(input)"
        );
        unknownCategory = new java.util.HashMap<>(unknownCategory);
        unknownCategory.put("category", "MADE_UP");

        var unknownSeverity = finding(
                "src/App.java", 2, "validate(input)"
        );
        unknownSeverity = new java.util.HashMap<>(unknownSeverity);
        unknownSeverity.put("severity", "EXTREME");

        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1 +2 @@\n+validate(input);"
                )),
                List.of(unknownFile, unknownCategory, unknownSeverity)
        );

        assertTrue(result.findings().isEmpty());
        assertEquals(3, result.rejectedCount());
    }

    @Test
    void rejectsInvalidConfidenceAndOversizedFields() {
        var invalidConfidence = new java.util.HashMap<>(
                finding("src/App.java", 2, "validate(input)")
        );
        invalidConfidence.put("confidence", 1.5);

        var oversizedExplanation = new java.util.HashMap<>(
                finding("src/App.java", 2, "validate(input)")
        );
        oversizedExplanation.put("explanation", "x".repeat(2_001));

        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1 +2 @@\n+validate(input);"
                )),
                List.of(invalidConfidence, oversizedExplanation)
        );

        assertTrue(result.findings().isEmpty());
        assertEquals(2, result.rejectedCount());
    }

    @Test
    void rejectsEvidenceFromUnavailablePatches() {
        var missingPatch =
                new GitHubPatchPreparationService.PreparedPatch(
                        "src/App.java",
                        "MISSING",
                        null,
                        null,
                        0
                );

        var result = validator.validate(
                List.of(missingPatch),
                List.of(finding(
                        "src/App.java", 2, "validate(input)"
                ))
        );

        assertTrue(result.findings().isEmpty());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void rejectsDuplicateFindings() {
        var sameFinding = finding(
                "src/App.java", 2, "validate(input)"
        );

        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1 +2 @@\n+validate(input);"
                )),
                List.of(sameFinding, sameFinding)
        );

        assertEquals(1, result.findings().size());
        assertEquals(1, result.rejectedCount());
    }

    @Test
    void supportsMultipleHunksAndAddedLineNumberTracking() {
        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1,2 +1,3 @@\n"
                                + " first();\n"
                                + "-removed();\n"
                                + "+addedOne();\n"
                                + " second();\n"
                                + "@@ -20 +30,2 @@\n"
                                + "+addedTwo();\n"
                                + " last();"
                )),
                List.of(
                        finding("src/App.java", 2, "addedOne()"),
                        finding("src/App.java", 30, "addedTwo()")
                )
        );

        assertEquals(2, result.findings().size());
        assertEquals(0, result.rejectedCount());
    }

    @Test
    void reportsSpecificRejectionReasonsWithoutExposingFindingContent() {
        var invalidFields = new java.util.HashMap<>(
                finding("src/App.java", 2, "validate(input)")
        );
        invalidFields.put("category", "UNKNOWN");

        var duplicate = finding(
                "src/App.java", 2, "validate(input)"
        );

        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1 +2 @@\n+validate(input);"
                )),
                List.of(
                        "not-a-finding",
                        finding("src/Other.java", 2, "validate(input)"),
                        finding("src/App.java", 3, "validate(input)"),
                        finding("src/App.java", 2, "wrongQuote()"),
                        invalidFields,
                        duplicate,
                        duplicate
                )
        );

        assertEquals(1, result.findings().size());
        assertEquals(6, result.rejectedCount());
        assertEquals(Map.of(
                "INVALID_SHAPE", 1,
                "FILE_NOT_FOUND", 1,
                "LINE_NOT_ADDED", 1,
                "INVALID_FIELDS", 1,
                "DUPLICATE", 2
        ), result.rejectionReasons());
    }



    @Test
    void rejectsSensitiveDataFindingOnMockFixtureWithoutLoggingSink() {
        var raw = new java.util.HashMap<String, Object>(
                finding(
                        "src/test/java/example/GitHubClientTest.java",
                        399,
                        "sensitive-upstream-response"
                )
        );
        raw.put("category", "SECURITY");
        raw.put("severity", "MEDIUM");
        raw.put("rule", "Sensitive Data Exposure");
        raw.put("explanation",
                "The sensitive response body and request ID could be exposed in logs.");

        var result = validator.validate(
                List.of(patch(
                        "src/test/java/example/GitHubClientTest.java",
                        "@@ -398,0 +399,3 @@\n"
                                + "+.andRespond(withStatus(HttpStatus.NOT_FOUND)\n"
                                + "+    .body(\"sensitive-upstream-response\")\n"
                                + "+    .header(\"X-GitHub-Request-Id\", \"sensitive-request-id\");"
                )),
                List.of(raw)
        );

        assertTrue(result.findings().isEmpty());
        assertEquals(1, result.rejectedCount());
        assertEquals(
                1,
                result.rejectionReasons().get("UNVERIFIED_SENSITIVE_DATA_EXPOSURE")
        );
    }

    @Test
    void rejectsCredentialKeywordOnlyInsideLoggingMessage() {
        var raw = new java.util.HashMap<String, Object>(
                finding(
                        "src/main/java/example/AuthService.java",
                        41,
                        "logger.warn"
                )
        );
        raw.put("category", "SECURITY");
        raw.put("severity", "HIGH");
        raw.put("rule", "Logging Sensitive Data");
        raw.put("explanation", "The credential is exposed in logs.");

        var result = validator.validate(
                List.of(patch(
                        "src/main/java/example/AuthService.java",
                        "@@ -40,0 +41 @@\n"
                                + "+logger.warn(\"Authentication failed; credential rejected\");"
                )),
                List.of(raw)
        );

        assertTrue(result.findings().isEmpty());
        assertEquals(1, result.rejectedCount());
        assertEquals(
                1,
                result.rejectionReasons().get("UNVERIFIED_SENSITIVE_DATA_EXPOSURE")
        );
    }

    @Test
    void acceptsProductionCredentialLoggingAsHighSecurityFindingOnSinkLine() {
        var raw = new java.util.HashMap<String, Object>(
                finding(
                        "src/main/java/example/AuthService.java",
                        41,
                        "String apiKey"
                )
        );
        raw.put("category", "CONFIGURATION");
        raw.put("severity", "LOW");
        raw.put("rule", "Logging Sensitive Data");
        raw.put("explanation",
                "The production API key is logged and could be exposed.");

        var result = validator.validate(
                List.of(patch(
                        "src/main/java/example/AuthService.java",
                        "@@ -40,0 +41,2 @@\n"
                                + "+String apiKey = credentialStore.loadProductionApiKey();\n"
                                + "+logger.warn(\"Authentication failed; rejected credential={}\", apiKey);"
                )),
                List.of(raw)
        );

        assertEquals(1, result.findings().size());
        assertEquals(0, result.rejectedCount());
        assertEquals("SECURITY", result.findings().get(0).category());
        assertEquals("HIGH", result.findings().get(0).severity());
        assertEquals(42, result.findings().get(0).line());
        assertTrue(result.findings().get(0).evidence().contains("logger.warn"));
    }

    @Test
    void derivesEvidenceFromTheAddedLineWhenModelProvidesOnlyLineNumber() {
        var rawFinding = new java.util.LinkedHashMap<String, Object>();
        rawFinding.put("file", "src/App.java");
        rawFinding.put("category", "VALIDATION");
        rawFinding.put("severity", "MEDIUM");
        rawFinding.put("rule", "Missing input validation");
        rawFinding.put("explanation", "The changed code accepts unchecked input.");
        rawFinding.put("recommendation", "Validate the input before processing.");
        rawFinding.put("confidence", 0.85);
        rawFinding.put("evidence", Map.of("line", 2));

        var result = validator.validate(
                List.of(patch(
                        "src/App.java",
                        "@@ -1,2 +1,3 @@\n"
                                + " context\n"
                                + "+String value = request.getParameter();\n"
                                + " unchanged"
                )),
                List.of(rawFinding)
        );

        assertEquals(1, result.findings().size());
        assertEquals(0, result.rejectedCount());
        assertEquals(
                "String value = request.getParameter();",
                result.findings().get(0).evidence()
        );
    }
}
