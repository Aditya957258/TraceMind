package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TestFileDiscoveryServiceTest {

    private final TestFileDiscoveryService service =
            new TestFileDiscoveryService();

    @Test
    void discoversJavaTests() {
        assertTrue(service.isTestFile(
                "backend/src/test/java/AppTest.java"));
        assertTrue(service.isTestFile(
                "src/test/java/AppTests.java"));
        assertTrue(service.isTestFile(
                "src/test/java/AppIT.java"));
        assertFalse(service.isTestFile(
                "src/main/java/App.java"));
        assertFalse(service.isTestFile(
                "src/main/java/Audit.java"));
    }

    @Test
    void discoversJavaScriptAndTypeScriptTests() {
        for (String path : List.of(
                "src/App.test.js",
                "src/App.spec.jsx",
                "src/App.test.ts",
                "src/App.spec.tsx",
                "src/App.test.mjs",
                "src/App.spec.cts",
                "src/__tests__/App.tsx",
                "__tests__/App.js")) {

            assertTrue(service.isTestFile(path), path);
        }

        assertFalse(service.isTestFile("src/App.tsx"));
        assertFalse(service.isTestFile(
                "src/__tests__/types.d.ts"));
    }

    @Test
    void discoversDirectoryBasedJavaScriptTests() {
        for (String path : List.of(
                "test/res.send.js",
                "test/res.sendStatus.js",
                "tests/response.js",
                "packages/api/test/request.js",
                "packages/ui/tests/App.tsx")) {
            assertTrue(service.isTestFile(path), path);
        }
    }

    @Test
    void excludesTestSupportFiles() {
        for (String path : List.of(
                "test/fixtures/data.js",
                "test/helpers/setup.js",
                "tests/support/client.ts",
                "test/setup.js",
                "tests/teardown.ts",
                "test/utils.js",
                "__tests__/__mocks__/client.js",
                "__tests__/__snapshots__/data.js",
                "packages/api/test/resources/config.js",
                "test/types.d.ts")) {
            assertFalse(service.isTestFile(path), path);
        }
    }

    @Test
    void avoidsJavaSuffixFalsePositives() {
        for (String path : List.of(
                "src/main/java/Contest.java",
                "src/main/java/Latest.java",
                "src/test/java/Audit.java",
                "src/test/java/Visit.java")) {
            assertFalse(service.isTestFile(path), path);
        }

        assertTrue(service.isTestFile(
                "src/test/java/AuthServiceTest.java"));
        assertTrue(service.isTestFile(
                "src/test/java/AuthServiceTests.java"));
        assertTrue(service.isTestFile(
                "src/test/java/AuthServiceIT.java"));
    }

    @Test
    void discoversPythonAndGoTests() {
        assertTrue(service.isTestFile(
                "tests/test_auth.py"));
        assertTrue(service.isTestFile(
                "auth_test.py"));
        assertTrue(service.isTestFile(
                "internal/auth_test.go"));

        assertFalse(service.isTestFile("auth.py"));
        assertFalse(service.isTestFile("auth.go"));
    }

    @Test
    void excludesGeneratedAndDependencyDirectories() {
        for (String path : List.of(
                "node_modules/pkg/index.test.js",
                "backend/target/AppTest.java",
                "frontend/dist/App.test.js",
                "build/AppTest.java",
                "vendor/auth_test.go",
                ".venv/test_auth.py",
                "coverage/App.test.ts",
                ".git/AppTest.java",
                "backend/src/test/resources/AppTest.java")) {

            assertFalse(service.isTestFile(path), path);
        }
    }

    @Test
    void rejectsInvalidAndUnsupportedPaths() {
        assertFalse(service.isTestFile(null));
        assertFalse(service.isTestFile(""));
        assertFalse(service.isTestFile("   "));
        assertFalse(service.isTestFile("README.md"));
        assertFalse(service.isTestFile("test-data.json"));
        assertFalse(service.isTestFile("tests/config.yml"));
    }

    @Test
    void discoversSortedUniqueTestFiles() {
        Map<String, Object> tree = Map.of(
                "tree", List.of(
                        blob("src/Z.test.ts"),
                        blob("src/A.test.ts"),
                        blob("src/Z.test.ts"),
                        blob("src/App.ts"),
                        blob("node_modules/A.test.ts"),
                        Map.of(
                                "type", "tree",
                                "path", "ExampleTest.java"
                        ),
                        Map.of("type", "blob")
                )
        );

        assertEquals(
                List.of("src/A.test.ts", "src/Z.test.ts"),
                service.discover(tree)
        );
    }

    @Test
    void handlesEmptyRepositoryTree() {
        assertEquals(
                List.of(),
                service.discover(Map.of("tree", List.of()))
        );
    }

    @Test
    void rejectsMissingTreeEvidence() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.discover(Map.of())
        );
    }

    private Map<String, String> blob(String path) {
        return Map.of(
                "type", "blob",
                "path", path
        );
    }
}
