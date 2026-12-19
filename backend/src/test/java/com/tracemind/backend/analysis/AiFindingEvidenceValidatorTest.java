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
