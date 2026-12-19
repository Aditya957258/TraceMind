package com.tracemind.backend.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

@Service
public class GitHubPatchPreparationService {

    static final int MAX_CHANGED_FILES = 30;
    static final int MAX_PATCH_CHARACTERS_PER_FILE = 20_000;
    static final int MAX_TOTAL_PATCH_CHARACTERS = 120_000;

    private static final Set<String> UNSUPPORTED_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "ico",
            "pdf", "zip", "jar", "class", "exe", "dll",
            "so", "dylib", "woff", "woff2", "ttf", "mp4",
            "mp3", "wav", "sqlite", "db", "bin"
    );

    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"
    );

    private static final Pattern AUTHORIZATION = Pattern.compile(
            "(?im)(Authorization\\s*:\\s*(?:Bearer|Basic)\\s+)[^\\s]+"
    );

    private static final Pattern ASSIGNED_SECRET = Pattern.compile(
            "(?im)([\"']?(?:password|passwd|secret|api[_-]?key|access[_-]?token"
                    + "|aws[_-]?secret[_-]?access[_-]?key)[\"']?"
                    + "\\s*[=:]\\s*[\"']?)[^\\s\"',;]+"
    );

    private static final Pattern AWS_ACCESS_KEY = Pattern.compile(
            "\\bAKIA[0-9A-Z]{16}\\b"
    );

    private static final Pattern GITHUB_TOKEN = Pattern.compile(
            "\\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\\b"
    );

    private static final Pattern GENERIC_BEARER = Pattern.compile(
            "(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]{20,}"
    );

    public record PreparedPatch(
            String file,
            String status,
            String originalPatch,
            String sanitizedPatch,
            int includedCharacters
    ) {}

    public record PreparationResult(
            List<PreparedPatch> patches,
            Map<String, Object> coverage
    ) {}

    public PreparationResult prepare(List<?> changedFiles) {
        List<PreparedPatch> prepared = new ArrayList<>();

        int available = 0;
        int missing = 0;
        int truncated = 0;
        int skipped = 0;
        int unsupported = 0;
        int totalCharacters = 0;
        int processedFiles = 0;

        for (Object item : changedFiles) {
            if (!(item instanceof Map<?, ?> file)
                    || !(file.get("filename") instanceof String path)) {
                continue;
            }

            if (processedFiles >= MAX_CHANGED_FILES) {
                prepared.add(new PreparedPatch(
                        path, "SKIPPED_LIMIT", null, null, 0
                ));
                skipped++;
                continue;
            }

            processedFiles++;

            // Binary and unsupported files must never enter AI context,
            // even if GitHub happens to provide a textual patch.
            if (isUnsupported(path)) {
                prepared.add(new PreparedPatch(
                        path, "UNSUPPORTED", null, null, 0
                ));
                unsupported++;
                continue;
            }

            Object rawPatch = file.get("patch");

            if (!(rawPatch instanceof String patch) || patch.isBlank()) {
                prepared.add(new PreparedPatch(
                        path, "MISSING", null, null, 0
                ));
                missing++;
                continue;
            }

            int remaining = MAX_TOTAL_PATCH_CHARACTERS - totalCharacters;

            if (remaining <= 0) {
                prepared.add(new PreparedPatch(
                        path, "SKIPPED_LIMIT", null, null, 0
                ));
                skipped++;
                continue;
            }

            int allowed = Math.min(
                    MAX_PATCH_CHARACTERS_PER_FILE,
                    remaining
            );

            String original = patch.substring(
                    0, Math.min(patch.length(), allowed)
            );

            // Redact the complete patch before truncating AI context.
            // This prevents partial private-key blocks crossing the
            // character boundary from leaking into sanitized content.
            String sanitized = redactSecrets(patch);

            if (sanitized.length() > allowed) {
                sanitized = sanitized.substring(0, allowed);
            }

            boolean wasTruncated = patch.length() > allowed;

            String status = wasTruncated ? "TRUNCATED" : "AVAILABLE";

            prepared.add(new PreparedPatch(
                    path,
                    status,
                    original,
                    sanitized,
                    original.length()
            ));

            totalCharacters += original.length();

            if (wasTruncated) {
                truncated++;
            } else {
                available++;
            }
        }

        int eligible = available + truncated;

        String coverageStatus;

        if (eligible == 0) {
            coverageStatus = "NONE";
        } else if (missing == 0
                && truncated == 0
                && skipped == 0
                && unsupported == 0) {
            coverageStatus = "COMPLETE";
        } else {
            coverageStatus = "PARTIAL";
        }

        Map<String, Object> coverage = new LinkedHashMap<>();

        coverage.put("status", coverageStatus);
        coverage.put("changedFileCount", changedFiles.size());
        coverage.put("processedFileCount", processedFiles);
        coverage.put("eligibleFileCount", eligible);
        coverage.put("availableFileCount", available);
        coverage.put("missingPatchCount", missing);
        coverage.put("truncatedPatchCount", truncated);
        coverage.put("skippedFileCount", skipped);
        coverage.put("unsupportedFileCount", unsupported);
        coverage.put("totalPatchCharacters", totalCharacters);
        coverage.put("maxChangedFiles", MAX_CHANGED_FILES);
        coverage.put(
                "maxCharactersPerFile",
                MAX_PATCH_CHARACTERS_PER_FILE
        );
        coverage.put(
                "maxTotalCharacters",
                MAX_TOTAL_PATCH_CHARACTERS
        );

        return new PreparationResult(
                List.copyOf(prepared),
                Map.copyOf(coverage)
        );
    }

    private String redactSecrets(String patch) {
        Matcher privateKeyMatcher = PRIVATE_KEY.matcher(patch);
        StringBuffer privateKeyRedacted = new StringBuffer();

        while (privateKeyMatcher.find()) {
            String matchedKey = privateKeyMatcher.group();

            long newlineCount = matchedKey.chars()
                    .filter(character -> character == '\n')
                    .count();

            String replacement = "[REDACTED PRIVATE KEY]"
                    + "\n".repeat((int) newlineCount);

            privateKeyMatcher.appendReplacement(
                    privateKeyRedacted,
                    Matcher.quoteReplacement(replacement)
            );
        }

        privateKeyMatcher.appendTail(privateKeyRedacted);
        String result = privateKeyRedacted.toString();

        result = AUTHORIZATION.matcher(result)
                .replaceAll("$1[REDACTED]");

        result = ASSIGNED_SECRET.matcher(result)
                .replaceAll("$1[REDACTED]");

        result = AWS_ACCESS_KEY.matcher(result)
                .replaceAll("[REDACTED AWS ACCESS KEY]");

        result = GITHUB_TOKEN.matcher(result)
                .replaceAll("[REDACTED GITHUB TOKEN]");

        result = GENERIC_BEARER.matcher(result)
                .replaceAll("$1[REDACTED]");

        return result;
    }

    private boolean isUnsupported(String path) {
        int dot = path.lastIndexOf('.');

        if (dot < 0 || dot == path.length() - 1) {
            return false;
        }

        return UNSUPPORTED_EXTENSIONS.contains(
                path.substring(dot + 1).toLowerCase()
        );
    }
}
