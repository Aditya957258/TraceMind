package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Service;

@Service
public class TestFileDiscoveryService {

    private static final Set<String> EXCLUDED_DIRECTORIES = Set.of(
            ".git", "node_modules", "vendor", "target",
            "build", "dist", "coverage", ".next",
            ".venv", "venv", "__pycache__"
    );

    private static final Set<String> TEST_DIRECTORIES =
            Set.of("test", "tests", "__tests__");

    private static final Set<String> TEST_SUPPORT_DIRECTORIES =
            Set.of("fixtures", "__fixtures__", "helpers",
                    "__helpers__", "mocks", "__mocks__",
                    "support", "resources", "testdata",
                    "test-data", "snapshots", "__snapshots__");

    private static final Set<String> TEST_SUPPORT_NAMES =
            Set.of("setup", "teardown", "helper", "helpers",
                    "fixture", "fixtures", "utils",
                    "test-utils", "test-helpers");

    List<String> discover(RepositorySnapshot snapshot) {
        return discover(snapshot.tree());
    }

    List<String> discover(Map<?, ?> tree) {
        if (tree == null
                || !(tree.get("tree") instanceof List<?> entries)) {
            throw new IllegalArgumentException(
                    "Repository tree evidence is required."
            );
        }

        Set<String> tests = new TreeSet<>();

        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> file)
                    || !"blob".equals(file.get("type"))
                    || !(file.get("path") instanceof String path)) {
                continue;
            }

            if (isTestFile(path)) {
                tests.add(path);
            }
        }

        return List.copyOf(tests);
    }

    boolean isTestFile(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }

        String normalized = path.replace('\\', '/')
                .toLowerCase(Locale.ROOT);

        String[] segments = normalized.split("/");

        boolean insideTestDirectory = false;

        for (int i = 0; i < segments.length - 1; i++) {
            if (EXCLUDED_DIRECTORIES.contains(segments[i])) {
                return false;
            }

            if (TEST_DIRECTORIES.contains(segments[i])) {
                insideTestDirectory = true;
            }

            if (insideTestDirectory
                    && TEST_SUPPORT_DIRECTORIES.contains(segments[i])) {
                return false;
            }
        }

        if (normalized.startsWith("src/test/resources/")
                || normalized.contains("/src/test/resources/")) {
            return false;
        }

        String filename = segments.length == 0
                ? "" : segments[segments.length - 1];

        if (filename.endsWith(".java")) {
            String originalFilename =
                    path.replace('\\', '/');

            originalFilename = originalFilename.substring(
                    originalFilename.lastIndexOf('/') + 1);

            return originalFilename.endsWith("Test.java")
                    || originalFilename.endsWith("Tests.java")
                    || originalFilename.endsWith("IT.java")
                    && (normalized.startsWith("src/test/")
                    || normalized.contains("/src/test/"));
        }

        if (filename.matches(".*\\.(js|jsx|ts|tsx|mjs|cjs|mts|cts)$")) {
            if (filename.endsWith(".d.ts")
                    || filename.endsWith(".d.mts")
                    || filename.endsWith(".d.cts")) {
                return false;
            }

            String stem = filename.substring(
                    0, filename.lastIndexOf('.'));

            if (TEST_SUPPORT_NAMES.contains(stem)) {
                return false;
            }

            return filename.matches(
                    ".+\\.(test|spec)\\.(js|jsx|ts|tsx|mjs|cjs|mts|cts)$"
            ) || insideTestDirectory;
        }

        if (filename.endsWith(".py")) {
            return filename.startsWith("test_")
                    || filename.endsWith("_test.py");
        }

        return filename.endsWith("_test.go");
    }
}
