package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitHubPatchPreparationServiceTest {

    private final GitHubPatchPreparationService service =
            new GitHubPatchPreparationService();

    private Map<String, Object> file(String path, String patch) {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("filename", path);
        if (patch != null) {
            file.put("patch", patch);
        }
        return file;
    }

    @Test
    void preparesAvailablePatchAndReportsCompleteCoverage() {
        var result = service.prepare(List.of(
                file("src/App.java", "@@ -1 +1 @@\n-old\n+new")
        ));

        assertEquals(1, result.patches().size());
        assertEquals("AVAILABLE", result.patches().get(0).status());
        assertEquals(
                "@@ -1 +1 @@\n-old\n+new",
                result.patches().get(0).originalPatch()
        );
        assertEquals("COMPLETE", result.coverage().get("status"));
        assertEquals(1, result.coverage().get("eligibleFileCount"));
        assertEquals(1, result.coverage().get("availableFileCount"));
    }

    @Test
    void distinguishesMissingAndUnsupportedPatches() {
        var result = service.prepare(List.of(
                file("src/App.java", null),
                file("assets/logo.png", null)
        ));

        assertEquals("MISSING", result.patches().get(0).status());
        assertEquals("UNSUPPORTED", result.patches().get(1).status());
        assertEquals(1, result.coverage().get("missingPatchCount"));
        assertEquals(1, result.coverage().get("unsupportedFileCount"));
        assertEquals("NONE", result.coverage().get("status"));
    }

    @Test
    void marksBinaryFilesUnsupportedEvenWhenGitHubProvidesPatch() {
        var result = service.prepare(List.of(
                file("assets/logo.png", "@@ -1 +1 @@\n-binary-old\n+binary-new")
        ));

        var prepared = result.patches().get(0);

        assertEquals("UNSUPPORTED", prepared.status());
        assertNull(prepared.originalPatch());
        assertNull(prepared.sanitizedPatch());
        assertEquals(1, result.coverage().get("unsupportedFileCount"));
        assertEquals(0, result.coverage().get("eligibleFileCount"));
        assertEquals("NONE", result.coverage().get("status"));
    }

    @Test
    void redactsJsonSecretsAndAwsSecretAccessKeyAssignments() {
        String patch = """
                @@ -1,2 +1,2 @@
                +"api_key": "json-secret-value"
                +AWS_SECRET_ACCESS_KEY=aws-secret-value-example
                +ordinary application code
                """;

        var prepared = service.prepare(List.of(
                file("src/Config.java", patch)
        )).patches().get(0);

        String sanitized = prepared.sanitizedPatch();

        assertNotNull(sanitized);
        assertFalse(sanitized.contains("json-secret-value"));
        assertFalse(sanitized.contains("aws-secret-value-example"));
        assertTrue(sanitized.contains("ordinary application code"));

        // Original patch remains available internally for evidence validation.
        assertTrue(prepared.originalPatch().contains("json-secret-value"));
        assertTrue(prepared.originalPatch().contains("aws-secret-value-example"));
    }


    @Test
    void truncatesPatchAtPerFileCharacterLimit() {
        String patch = "x".repeat(20_001);

        var result = service.prepare(List.of(
                file("src/Large.java", patch)
        ));

        var prepared = result.patches().get(0);

        assertEquals("TRUNCATED", prepared.status());
        assertEquals(20_000, prepared.includedCharacters());
        assertEquals(20_000, prepared.originalPatch().length());
        assertEquals(1, result.coverage().get("truncatedPatchCount"));
        assertEquals("PARTIAL", result.coverage().get("status"));
    }

    @Test
    void enforcesTotalPatchCharacterLimit() {
        List<Map<String, Object>> files = new ArrayList<>();

        for (int i = 0; i < 7; i++) {
            files.add(file("src/File" + i + ".java", "x".repeat(20_000)));
        }

        var result = service.prepare(files);

        assertEquals(7, result.patches().size());
        assertEquals(120_000, result.coverage().get("totalPatchCharacters"));
        assertEquals(6, result.coverage().get("eligibleFileCount"));
        assertEquals(1, result.coverage().get("skippedFileCount"));
        assertEquals("SKIPPED_LIMIT", result.patches().get(6).status());
        assertEquals("PARTIAL", result.coverage().get("status"));
    }

    @Test
    void enforcesChangedFileLimit() {
        List<Map<String, Object>> files = new ArrayList<>();

        for (int i = 0; i < 35; i++) {
            files.add(file("src/File" + i + ".java", null));
        }

        var result = service.prepare(files);

        assertEquals(35, result.patches().size());
        assertEquals(30, result.coverage().get("processedFileCount"));
        assertEquals(5, result.coverage().get("skippedFileCount"));

        for (int i = 30; i < 35; i++) {
            assertEquals("SKIPPED_LIMIT", result.patches().get(i).status());
        }
    }

    @Test
    void redactsCommonSecretsWithoutChangingOrdinaryPatchContent() {
        String patch = """
                @@ -1,5 +1,5 @@
                +Authorization: Bearer abcdefghijklmnopqrstuvwxyz123456
                +password=super-secret-value
                +api_key: "another-secret-value"
                +AKIA1234567890ABCDEF
                +ghp_abcdefghijklmnopqrstuvwxyz1234567890
                +Bearer abcdefghijklmnopqrstuvwxyz123456
                +ordinary application code
                """;

        var prepared = service.prepare(List.of(
                file("src/Config.java", patch)
        )).patches().get(0);

        String sanitized = prepared.sanitizedPatch();

        assertNotNull(sanitized);
        assertFalse(sanitized.contains("super-secret-value"));
        assertFalse(sanitized.contains("another-secret-value"));
        assertFalse(sanitized.contains("AKIA1234567890ABCDEF"));
        assertFalse(sanitized.contains("ghp_abcdefghijklmnopqrstuvwxyz1234567890"));
        assertFalse(sanitized.contains("abcdefghijklmnopqrstuvwxyz123456"));
        assertTrue(sanitized.contains("ordinary application code"));

        // Original evidence is retained internally, not overwritten.
        assertTrue(prepared.originalPatch().contains("super-secret-value"));
    }

    @Test
    void redactsPrivateKeysWhilePreservingPatchLineCount() {
        String patch = """
                @@ -1,5 +1,5 @@
                +-----BEGIN PRIVATE KEY-----
                +private-key-line-one
                +private-key-line-two
                +-----END PRIVATE KEY-----
                +safe-code
                """;

        var prepared = service.prepare(List.of(
                file("src/KeyConfig.java", patch)
        )).patches().get(0);

        assertFalse(prepared.sanitizedPatch().contains("private-key-line-one"));
        assertFalse(prepared.sanitizedPatch().contains("private-key-line-two"));
        assertTrue(prepared.sanitizedPatch().contains("safe-code"));

        long originalNewlines = prepared.originalPatch()
                .chars().filter(character -> character == '\n').count();

        long sanitizedNewlines = prepared.sanitizedPatch()
                .chars().filter(character -> character == '\n').count();

        assertEquals(originalNewlines, sanitizedNewlines);
    }

    @Test
    void handlesEmptyComparisonWithoutInventingCoverage() {
        var result = service.prepare(List.of());

        assertTrue(result.patches().isEmpty());
        assertEquals("NONE", result.coverage().get("status"));
        assertEquals(0, result.coverage().get("changedFileCount"));
        assertEquals(0, result.coverage().get("totalPatchCharacters"));
    }

    @Test
    void reportsCoverageAsPartialWhenAnyPatchIsUnavailable() {
        var result = service.prepare(List.of(
                file("src/App.java", "@@ -1 +1 @@\n-old\n+new"),
                file("src/Large.java", null)
        ));

        assertEquals("PARTIAL", result.coverage().get("status"));
        assertEquals(1, result.coverage().get("eligibleFileCount"));
        assertEquals(1, result.coverage().get("missingPatchCount"));
        assertEquals(1, result.coverage().get("availableFileCount"));
        assertNull(result.patches().get(1).originalPatch());
    }

    @Test
    void redactsPrivateKeyWhenItsBlockCrossesThePatchLimit() {
        String privateKeyBody = "DISTINCTIVE_PRIVATE_KEY_SECRET";
        String prefix = "x".repeat(19_950);

        String patch = prefix
                + "\n-----BEGIN PRIVATE KEY-----\n"
                + privateKeyBody
                + "\n-----END PRIVATE KEY-----\n"
                + "safe-code";

        var prepared = service.prepare(List.of(
                file("src/BoundaryKey.java", patch)
        )).patches().get(0);

        assertEquals("TRUNCATED", prepared.status());
        assertEquals(20_000, prepared.includedCharacters());
        assertEquals(20_000, prepared.originalPatch().length());
        assertTrue(prepared.sanitizedPatch().length() <= 20_000);
        assertFalse(prepared.sanitizedPatch().contains(privateKeyBody));
        assertTrue(prepared.sanitizedPatch().contains("[REDACTED PRIVATE KEY]"));
    }

}
