package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

@Service
public class AiFindingEvidenceValidator {

    private static final Pattern HUNK_HEADER = Pattern.compile(
            "^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*$"
    );

    private static final Set<String> CATEGORIES = Set.of(
            "SECURITY", "AUTHENTICATION", "AUTHORIZATION",
            "API_COMPATIBILITY", "DATABASE", "VALIDATION",
            "ERROR_HANDLING", "DEPENDENCY", "CONFIGURATION",
            "BUSINESS_LOGIC", "TEST_COVERAGE"
    );

    private static final Set<String> SEVERITIES = Set.of(
            "CRITICAL", "HIGH", "MEDIUM", "LOW", "INFO"
    );

    private static final int MAX_FINDINGS = 100;
    private static final int MAX_FILE_LENGTH = 512;
    private static final int MAX_RULE_LENGTH = 120;
    private static final int MAX_EXPLANATION_LENGTH = 2_000;
    private static final int MAX_RECOMMENDATION_LENGTH = 1_000;
    private static final int MAX_EVIDENCE_LENGTH = 500;

    public record ValidatedFinding(
            String file,
            String category,
            String severity,
            String rule,
            String explanation,
            String recommendation,
            double confidence,
            int line,
            String evidence
    ) {}

    public record ValidationResult(
            List<ValidatedFinding> findings,
            int rejectedCount,
            Map<String, Integer> rejectionReasons
    ) {
        public ValidationResult(
                List<ValidatedFinding> findings,
                int rejectedCount) {
            this(findings, rejectedCount, Map.of());
        }
    }

    private record FindingValidation(
            ValidatedFinding finding,
            String rejectionReason
    ) {
        static FindingValidation accepted(ValidatedFinding finding) {
            return new FindingValidation(finding, null);
        }

        static FindingValidation rejected(String reason) {
            return new FindingValidation(null, reason);
        }
    }

    public ValidationResult validate(
            List<GitHubPatchPreparationService.PreparedPatch> patches,
            List<?> rawFindings) {

        if (patches == null || rawFindings == null) {
            return new ValidationResult(List.of(), 0, Map.of());
        }

        Map<String, Map<Integer, String>> addedLinesByFile =
                new HashMap<>();

        for (var patch : patches) {
            if (patch == null
                    || patch.sanitizedPatch() == null
                    || !Set.of("AVAILABLE", "TRUNCATED")
                            .contains(patch.status())) {
                continue;
            }

            // Validate against the same redacted patch supplied to the model.
            addedLinesByFile.putIfAbsent(
                    patch.file(),
                    extractAddedLines(patch.sanitizedPatch())
            );
        }

        List<ValidatedFinding> accepted = new ArrayList<>();
        Set<String> deduplicationKeys = new HashSet<>();
        Map<String, Integer> rejectionReasons = new HashMap<>();
        int rejected = 0;

        for (Object raw : rawFindings) {
            if (accepted.size() + rejected >= MAX_FINDINGS) {
                rejected++;
                rejectionReasons.put("LIMIT_EXCEEDED", rejectionReasons.getOrDefault("LIMIT_EXCEEDED", 0) + 1);
                continue;
            }

            FindingValidation validation =
                    validateOne(raw, addedLinesByFile);

            if (validation.finding() == null) {
                rejected++;
                rejectionReasons.put(
                        validation.rejectionReason(),
                        rejectionReasons.getOrDefault(validation.rejectionReason(), 0) + 1
                );
                continue;
            }

            ValidatedFinding finding = validation.finding();

            String key = finding.file() + "|"
                    + finding.category() + "|"
                    + finding.line() + "|"
                    + finding.rule();

            if (!deduplicationKeys.add(key)) {
                rejected++;
                rejectionReasons.put("DUPLICATE", rejectionReasons.getOrDefault("DUPLICATE", 0) + 1);
                continue;
            }

            accepted.add(finding);
        }

        return new ValidationResult(
                List.copyOf(accepted),
                rejected,
                Map.copyOf(rejectionReasons)
        );
    }

    private FindingValidation validateOne(
            Object raw,
            Map<String, Map<Integer, String>> addedLinesByFile) {

        if (!(raw instanceof Map<?, ?> finding)) {
            return FindingValidation.rejected("INVALID_SHAPE");
        }

        String file = stringValue(finding.get("file"), MAX_FILE_LENGTH);
        String category = stringValue(finding.get("category"), 64);
        String severity = stringValue(finding.get("severity"), 32);
        String rule = stringValue(finding.get("rule"), MAX_RULE_LENGTH);
        String explanation = stringValue(
                finding.get("explanation"), MAX_EXPLANATION_LENGTH
        );
        String recommendation = stringValue(
                finding.get("recommendation"), MAX_RECOMMENDATION_LENGTH
        );

        if (file == null || category == null || severity == null
                || rule == null || explanation == null
                || recommendation == null
                || !CATEGORIES.contains(category)
                || !SEVERITIES.contains(severity)) {
            return FindingValidation.rejected("INVALID_FIELDS");
        }

        Object confidenceValue = finding.get("confidence");

        if (confidenceValue == null) {
            return FindingValidation.rejected("MISSING_CONFIDENCE");
        }

        if (!(confidenceValue instanceof Number confidenceNumber)) {
            return FindingValidation.rejected("NON_NUMERIC_CONFIDENCE");
        }

        double confidence = confidenceNumber.doubleValue();

        if (!Double.isFinite(confidence)
                || confidence < 0.0 || confidence > 1.0) {
            return FindingValidation.rejected("OUT_OF_RANGE_CONFIDENCE");
        }

        if (!(finding.get("evidence") instanceof Map<?, ?> evidenceMap)) {
            return FindingValidation.rejected("MISSING_EVIDENCE_OBJECT");
        }

        Object lineValue = evidenceMap.get("line");

        if (!(lineValue instanceof Number lineNumber)) {
            return FindingValidation.rejected("INVALID_EVIDENCE_LINE_TYPE");
        }

        double rawLine = lineNumber.doubleValue();

        if (!Double.isFinite(rawLine)
                || rawLine < 1
                || rawLine != Math.rint(rawLine)
                || rawLine > Integer.MAX_VALUE) {
            return FindingValidation.rejected("INVALID_EVIDENCE_LINE_NUMBER");
        }

        int line = (int) rawLine;
        // Never trust model-generated quotes. The model identifies only
        // the line; TraceMind derives evidence from the sanitized patch.
        Map<Integer, String> addedLines = addedLinesByFile.get(file);

        if (addedLines == null) {
            return FindingValidation.rejected("FILE_NOT_FOUND");
        }

        // Do not report subjective mock/fixture cleanup as a test defect.
        // Concrete CI failures and incorrect fixtures remain eligible.
        if (isUnsupportedTestFixtureQualityClaim(
                file, category, rule, explanation, recommendation)) {
            return FindingValidation.rejected(
                    "UNSUPPORTED_TEST_FIXTURE_QUALITY_CLAIM"
            );
        }

        String actualAddedLine = addedLines.get(line);

        // Sensitive-data logging findings must be grounded in the actual
        // logging sink, even when the model cites a nearby assignment instead.
        if (isSensitiveLoggingFinding(rule, explanation)) {
            var loggingSink = addedLines.entrySet().stream()
                    .filter(entry -> isSensitiveLoggingSink(entry.getValue()))
                    .min(Map.Entry.comparingByKey())
                    .orElse(null);

            if (loggingSink == null) {
                return FindingValidation.rejected(
                        "UNVERIFIED_SENSITIVE_DATA_EXPOSURE"
                );
            }

            // Use only the exact added sink line from the sanitized patch.
            line = loggingSink.getKey();
            actualAddedLine = loggingSink.getValue();

            // A verified credential passed to a logging API is a security issue.
            category = "SECURITY";
            severity = "HIGH";
        } else if (actualAddedLine == null) {
            return FindingValidation.rejected("LINE_NOT_ADDED");
        }

        String groundedEvidence = actualAddedLine.substring(
                0, Math.min(actualAddedLine.length(), MAX_EVIDENCE_LENGTH)
        );

        return FindingValidation.accepted(new ValidatedFinding(
                file,
                category,
                severity,
                rule,
                explanation,
                recommendation,
                confidence,
                line,
                groundedEvidence
        ));
    }

    private boolean isUnsupportedTestFixtureQualityClaim(
            String file,
            String category,
            String rule,
            String explanation,
            String recommendation) {
        String normalizedPath = file.replace('\\', '/').toLowerCase();
        boolean testFile = normalizedPath.startsWith("src/test/")
                || normalizedPath.startsWith("src/integrationtest/");

        if (!testFile || !"TEST_COVERAGE".equals(category)) {
            return false;
        }

        String claim = (rule + " " + explanation + " " + recommendation)
                .toLowerCase();

        boolean refersToFixture = claim.contains("mock")
                || claim.contains("stub")
                || claim.contains("fixture");

        boolean subjectiveCleanupClaim =
                claim.contains("unnecessary mock")
                || claim.contains("unnecessary fixture")
                || claim.contains("unnecessary stub")
                || claim.contains("remove the mock")
                || claim.contains("remove this mock")
                || claim.contains("remove the fixture")
                || claim.contains("remove this fixture")
                || claim.contains("simplify the mock")
                || claim.contains("simplify the fixture");

        return refersToFixture && subjectiveCleanupClaim;
    }

    private boolean isSensitiveLoggingFinding(
            String rule,
            String explanation) {
        String claim = (rule + " " + explanation).toLowerCase();

        boolean mentionsLogging = claim.contains("log");
        boolean mentionsSensitiveData =
                claim.contains("credential")
                || claim.contains("api key")
                || claim.contains("apikey")
                || claim.contains("secret")
                || claim.contains("token")
                || claim.contains("password")
                || claim.contains("sensitive data");

        return mentionsLogging && mentionsSensitiveData;
    }

    private boolean isSensitiveLoggingSink(String line) {
        String normalized = line.toLowerCase();

        boolean loggingCall = normalized.matches(
                ".*\\b(?:logger|log)\\.(?:trace|debug|info|warn|error)\\s*\\(.*"
        );

        // Ignore quoted string literals: words in a log message are not
        // proof that a credential value is being passed to the logger.
        String codeOnly = normalized.replaceAll(
                "\"(?:\\\\.|[^\"\\\\])*\"",
                "\"\""
        );

        boolean referencesCredential =
                codeOnly.matches(".*\\b[a-z_$][\\w$]*(?:apikey|credential|secret|token|password)\\b.*")
                || codeOnly.matches(".*\\b(?:apikey|credential|secret|token|password)\\b.*");

        return loggingCall && referencesCredential;
    }

    private String stringValue(Object value, int maxLength) {
        if (!(value instanceof String text)
                || text.isBlank()
                || text.length() > maxLength) {
            return null;
        }

        return text.trim();
    }

    private Map<Integer, String> extractAddedLines(String patch) {
        Map<Integer, String> addedLines = new HashMap<>();
        int newLineNumber = -1;
        boolean insideHunk = false;

        for (String rawLine : patch.split("\n", -1)) {
            String line = rawLine.endsWith("\r")
                    ? rawLine.substring(0, rawLine.length() - 1)
                    : rawLine;

            Matcher header = HUNK_HEADER.matcher(line);

            if (header.matches()) {
                newLineNumber = Integer.parseInt(header.group(2));
                insideHunk = true;
                continue;
            }

            if (!insideHunk || line.isEmpty()) {
                continue;
            }

            char prefix = line.charAt(0);

            if (prefix == '+') {
                addedLines.put(newLineNumber, line.substring(1));
                newLineNumber++;
            } else if (prefix == ' ') {
                newLineNumber++;
            } else if (prefix == '-') {
                // Deleted lines do not advance the new-file line number.
            } else if (line.startsWith("\\ No newline")) {
                // Diff metadata does not represent source code.
            } else {
                insideHunk = false;
            }
        }

        return addedLines;
    }
}
