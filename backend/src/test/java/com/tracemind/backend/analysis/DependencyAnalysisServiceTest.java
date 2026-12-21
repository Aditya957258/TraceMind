
package com.tracemind.backend.analysis;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class DependencyAnalysisServiceTest {

    private record Fixture(
            DependencyAnalysisService service,
            MockRestServiceServer server) {}

    private Fixture createFixture() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        return new Fixture(new DependencyAnalysisService(builder), server);
    }

    private void expectJson(
            MockRestServiceServer server,
            String path,
            String body) {

        server.expect(requestTo("https://api.github.com" + path))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private String blobJson(String source) {
        String encoded = Base64.getEncoder().encodeToString(
                source.getBytes(StandardCharsets.UTF_8));

        return """
                {
                  "encoding": "base64",
                  "content": "%s"
                }
                """.formatted(encoded);
    }

    @Test
    void handlesExtensionlessRepositoryFiles() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": [
                    {
                      "path": "LICENSE",
                      "type": "blob",
                      "sha": "license-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals("acme/demo", result.get("repository"));
        assertEquals(0, result.get("analyzedFileCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        fixture.server().verify();
    }

    @Test
    void resolvesRelativeImportsAndSeparatesExternalPackages() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": [
                    {
                      "path": "src/App.tsx",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    },
                    {
                      "path": "src/utils.ts",
                      "type": "blob",
                      "sha": "utils-sha",
                      "size": 50
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("""
                        import { helper } from "./utils";
                        import React from "react";
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/utils-sha",
                blobJson("export const helper = () => true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals("acme/demo", result.get("repository"));
        assertEquals(2, result.get("analyzedFileCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "internal".equals(dependency.get("kind"))
                        && "src/utils.ts".equals(dependency.get("target"))));

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "external".equals(dependency.get("kind"))
                        && "react".equals(dependency.get("import"))));

        fixture.server().verify();
    }

    @Test
    void resolvesJavaTypesStaticImportsAndPackageWildcards() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/main/java/com/acme/service/OrderService.java",
                      "type": "blob",
                      "sha": "service-sha",
                      "size": 100
                    },
                    {
                      "path": "src/main/java/com/acme/model/Order.java",
                      "type": "blob",
                      "sha": "order-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/order-sha",
                blobJson("""
                        package com.acme.model;
                        public class Order {
                            public static final String STATUS = "READY";
                        }
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-sha",
                blobJson("""
                        package com.acme.service;
                        import com.acme.model.Order;
                        import static com.acme.model.Order.STATUS;
                        import com.acme.model.*;
                        import java.util.List;
                        public class OrderService {}
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.model.Order".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))
                        && "src/main/java/com/acme/model/Order.java"
                                .equals(dependency.get("target"))));

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.model.Order.STATUS".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))
                        && "src/main/java/com/acme/model/Order.java"
                                .equals(dependency.get("target"))));

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.model.*".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))
                        && "src/main/java/com/acme/model/Order.java"
                                .equals(dependency.get("target"))));

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "java.util.List".equals(dependency.get("import"))
                        && "external".equals(dependency.get("kind"))));

        fixture.server().verify();
    }

    @Test
    void doesNotIndexJavaTypesDeclaredOnlyInsideComments() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/main/java/com/acme/Fake.java", "type": "blob", "sha": "fake-sha", "size": 100},
                    {"path": "src/main/java/com/acme/Consumer.java", "type": "blob", "sha": "consumer-sha", "size": 100}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/consumer-sha",
                blobJson("""
                        package com.acme;
                        import com.acme.Phantom;
                        public class Consumer {}
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/fake-sha",
                blobJson("""
                        package com.acme;
                        // public class Phantom {}
                        public class RealType {}
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.Phantom".equals(dependency.get("import"))
                        && "external".equals(dependency.get("kind"))));

        assertTrue(dependencies.stream().noneMatch(dependency ->
                "com.acme.Phantom".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))));

        fixture.server().verify();
    }

    @Test
    void doesNotIndexJavaTypesDeclaredInsideCommentsOrLiterals() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/main/java/com/acme/Consumer.java", "type": "blob", "sha": "consumer-sha", "size": 100},
                    {"path": "src/main/java/com/acme/Fake.java", "type": "blob", "sha": "fake-sha", "size": 100}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/consumer-sha",
                blobJson("""
                        package com.acme;
                        import com.acme.BlockPhantom;
                        import com.acme.StringPhantom;
                        import com.acme.TextPhantom;
                        import com.acme.RealType;
                        public class Consumer {}
                        """)
        );

        String fakeSource =
                "package com.acme;\n"
                + "/* public class BlockPhantom {} */\n"
                + "public class RealType {}\n"
                + "class Holder {\n"
                + "    String declaration = \"public class StringPhantom {}\";\n"
                + "    String example = \"\"\"\n"
                + "        public class TextPhantom {}\n"
                + "        \"\"\";\n"
                + "}\n";

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/fake-sha",
                blobJson(fakeSource)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.RealType".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))),
                "A genuine Java type declaration must still be indexed");

        for (String phantom : List.of(
                "com.acme.BlockPhantom",
                "com.acme.StringPhantom",
                "com.acme.TextPhantom")) {
            assertTrue(dependencies.stream().anyMatch(dependency ->
                    phantom.equals(dependency.get("import"))
                            && "external".equals(dependency.get("kind"))),
                    phantom + " should remain external");

            assertTrue(dependencies.stream().noneMatch(dependency ->
                    phantom.equals(dependency.get("import"))
                            && "internal".equals(dependency.get("kind"))),
                    phantom + " must not be indexed as an internal type");
        }

        fixture.server().verify();
    }

    @Test
    void indexesJavaTypeWithoutPackageDeclaration() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "Helper.java",
                      "type": "blob",
                      "sha": "helper-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/helper-sha",
                blobJson("""
                        public class Helper {
                            public String value() {
                                return "ready";
                            }
                        }
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        fixture.server().verify();
    }

    @Test
    void resolvesNestedJavaImportThroughEnclosingTypeFallback() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/main/java/com/acme/model/Order.java",
                      "type": "blob",
                      "sha": "order-sha",
                      "size": 100
                    },
                    {
                      "path": "src/main/java/com/acme/service/OrderService.java",
                      "type": "blob",
                      "sha": "service-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/order-sha",
                blobJson("""
                        package com.acme.model;
                        public class Order {
                            public static class Status {}
                        }
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-sha",
                blobJson("""
                        package com.acme.service;
                        import com.acme.model.Order.Status;
                        public class OrderService {}
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.model.Order.Status".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))
                        && "src/main/java/com/acme/model/Order.java"
                                .equals(dependency.get("target"))));

        assertEquals(0, result.get("unresolvedImportCount"));
        fixture.server().verify();
    }

    @Test
    void resolvesJavaWildcardImportThroughEnclosingTypeFallback() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/main/java/com/acme/model/Order.java",
                      "type": "blob",
                      "sha": "order-sha",
                      "size": 100
                    },
                    {
                      "path": "src/main/java/com/acme/service/OrderService.java",
                      "type": "blob",
                      "sha": "service-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/order-sha",
                blobJson("""
                        package com.acme.model;
                        public class Order {
                            public static class Status {}
                        }
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-sha",
                blobJson("""
                        package com.acme.service;
                        import com.acme.model.Order.*;
                        public class OrderService {}
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.model.Order.*".equals(dependency.get("import"))
                        && "internal".equals(dependency.get("kind"))
                        && "src/main/java/com/acme/model/Order.java"
                                .equals(dependency.get("target"))));

        assertEquals(0, result.get("unresolvedImportCount"));
        fixture.server().verify();
    }

    @Test
    void excludesSourceFileFromSamePackageWildcardDependencies() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/main/java/com/acme/model/Order.java",
                      "type": "blob",
                      "sha": "order-sha",
                      "size": 100
                    },
                    {
                      "path": "src/main/java/com/acme/model/Service.java",
                      "type": "blob",
                      "sha": "service-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/order-sha",
                blobJson("""
                        package com.acme.model;
                        public class Order {}
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-sha",
                blobJson("""
                        package com.acme.model;
                        import com.acme.model.*;
                        public class Service {}
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "com.acme.model.*".equals(dependency.get("import"))
                        && "src/main/java/com/acme/model/Order.java"
                                .equals(dependency.get("target"))));

        assertTrue(dependencies.stream().noneMatch(dependency ->
                "src/main/java/com/acme/model/Service.java"
                        .equals(dependency.get("target"))));

        fixture.server().verify();
    }

    @Test
    void deduplicatesRepeatedJavaImports() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/main/java/com/acme/model/Order.java",
                      "type": "blob",
                      "sha": "order-sha",
                      "size": 100
                    },
                    {
                      "path": "src/main/java/com/acme/service/OrderService.java",
                      "type": "blob",
                      "sha": "service-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/order-sha",
                blobJson("""
                        package com.acme.model;
                        public class Order {}
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-sha",
                blobJson("""
                        package com.acme.service;
                        import com.acme.model.Order;
                        import com.acme.model.Order;
                        public class OrderService {}
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        long matchingDependencies = dependencies.stream()
                .filter(dependency ->
                        "com.acme.model.Order".equals(dependency.get("import")))
                .count();

        assertEquals(1, matchingDependencies);
        assertEquals(1, result.get("dependencyCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        fixture.server().verify();
    }

    @Test
    void reportsUnresolvedRelativeImportsSeparately() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("import thing from './missing';")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(0, result.get("dependencyCount"));
        assertEquals(1, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var unresolved =
                (java.util.List<Map<String, Object>>) result.get("unresolvedImports");

        assertEquals("./missing", unresolved.get(0).get("import"));
        assertEquals("src/App.ts", unresolved.get(0).get("source"));

        fixture.server().verify();
    }

    @Test
    void resolvesRelativeImportUsingSupportedExtensionFallback() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    },
                    {
                      "path": "src/utils.ts",
                      "type": "blob",
                      "sha": "utils-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("import utils from './utils';")
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/utils-sha",
                blobJson("export default function utils() {}")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("analyzedFileCount"));
        assertEquals(1, result.get("dependencyCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertEquals("src/App.ts", dependencies.get(0).get("source"));
        assertEquals("./utils", dependencies.get(0).get("import"));
        assertEquals("src/utils.ts", dependencies.get(0).get("target"));
        assertEquals("internal", dependencies.get(0).get("kind"));

        fixture.server().verify();
    }

    @Test
    void resolvesRelativeImportUsingDirectoryIndexFallback() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    },
                    {
                      "path": "src/utils/index.ts",
                      "type": "blob",
                      "sha": "utils-index-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("import utils from './utils';")
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/utils-index-sha",
                blobJson("export default function utils() {}")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("analyzedFileCount"));
        assertEquals(1, result.get("dependencyCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertEquals("src/App.ts", dependencies.get(0).get("source"));
        assertEquals("./utils", dependencies.get(0).get("import"));
        assertEquals("src/utils/index.ts", dependencies.get(0).get("target"));
        assertEquals("internal", dependencies.get(0).get("kind"));

        fixture.server().verify();
    }

    @Test
    void rejectsRelativeImportThatEscapesRepositoryRoot() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("import outside from '../../../outside';")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(0, result.get("dependencyCount"));
        assertEquals(1, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var unresolved =
                (java.util.List<Map<String, Object>>) result.get("unresolvedImports");

        assertEquals("../../../outside", unresolved.get(0).get("import"));
        assertEquals("src/App.ts", unresolved.get(0).get("source"));

        fixture.server().verify();
    }

    @Test
    void resolvesRelativeImportUsingWindowsPathSeparators() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    },
                    {
                      "path": "src/utils/helper.ts",
                      "type": "blob",
                      "sha": "helper-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("import helper from '.\\\\utils\\\\helper';")
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/helper-sha",
                blobJson("export default function helper() {}")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("analyzedFileCount"));
        assertEquals(1, result.get("dependencyCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertEquals("src/App.ts", dependencies.get(0).get("source"));
        assertEquals(".\\\\utils\\\\helper", dependencies.get(0).get("import"));
        assertEquals("src/utils/helper.ts", dependencies.get(0).get("target"));
        assertEquals("internal", dependencies.get(0).get("kind"));

        fixture.server().verify();
    }

    @Test
    void analyzesDependenciesForRequestedNestedBranch() {
        Fixture fixture = createFixture();
        String requestedRef = "feature/my-change";

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/feature%2Fmy-change?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": []
                }
                """
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo", requestedRef);

        assertEquals("main", result.get("defaultBranch"));
        assertEquals(requestedRef, result.get("analyzedRef"));
        assertEquals(0, result.get("analyzedFileCount"));

        fixture.server().verify();
    }

    @Test
    void rejectsInvalidReferenceWithoutCallingGitHub() {
        Fixture fixture = createFixture();

        for (String invalidRef : java.util.List.of(
                "../invalid",
                "feature/.hidden",
                "feature/name.",
                "feature/config.lock")) {

            ResponseStatusException exception = assertThrows(
                    ResponseStatusException.class,
                    () -> fixture.service().analyze(
                            "acme", "demo", invalidRef),
                    "Expected invalid reference to be rejected: " + invalidRef
            );

            assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        }

        fixture.server().verify();
    }

    @Test
    void rejectsInvalidRepositoryNamesWithoutCallingGitHub() {
        Fixture fixture = createFixture();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "../invalid"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        fixture.server().verify();
    }

    @Test
    void mapsGitHubNotFoundToNotFound() {
        Fixture fixture = createFixture();

        fixture.server()
                .expect(requestTo("https://api.github.com/repos/acme/missing"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "missing"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        fixture.server().verify();
    }

    @Test
    void mapsGitHubRateLimitToTooManyRequests() {
        Fixture fixture = createFixture();

        fixture.server()
                .expect(requestTo("https://api.github.com/repos/acme/demo"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo"));

        assertEquals(
                HttpStatus.TOO_MANY_REQUESTS,
                exception.getStatusCode()
        );

        fixture.server().verify();
    }

    @Test
    void calculatesDirectAndTransitiveImpactForDependencyChain() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": [
                    {
                      "path": "src/App.tsx",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    },
                    {
                      "path": "src/Service.ts",
                      "type": "blob",
                      "sha": "service-sha",
                      "size": 100
                    },
                    {
                      "path": "src/Repository.ts",
                      "type": "blob",
                      "sha": "repository-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("""
                        import { run } from "./Service";
                        export const app = () => run();
                        """)
        );

        // Match the actual blob request order from DependencyAnalysisService.
        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/repository-sha",
                blobJson("""
                        export const load = () => "data";
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-sha",
                blobJson("""
                        import { load } from "./Repository";
                        export const run = () => load();
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        Map<String, Object> impactAnalysis =
                (Map<String, Object>) result.get("impactAnalysis");

        assertTrue(impactAnalysis.containsKey("src/Repository.ts"));

        @SuppressWarnings("unchecked")
        Map<String, Object> repositoryImpact =
                (Map<String, Object>) impactAnalysis.get("src/Repository.ts");

        @SuppressWarnings("unchecked")
        var directDependents =
                (java.util.List<String>) repositoryImpact.get("directDependents");

        @SuppressWarnings("unchecked")
        var transitiveDependents =
                (java.util.List<String>) repositoryImpact.get("transitiveDependents");

        assertEquals(
                java.util.List.of("src/Service.ts"),
                directDependents
        );

        assertEquals(
                java.util.List.of("src/App.tsx"),
                transitiveDependents
        );

        assertEquals(2, repositoryImpact.get("impactCount"));
        assertEquals(
                Map.of("src/Service.ts", 1, "src/App.tsx", 2),
                repositoryImpact.get("dependentDistances")
        );
        assertEquals(2, repositoryImpact.get("maxImpactDepth"));
        assertEquals(false, repositoryImpact.get("participatesInCycle"));

        fixture.server().verify();
    }

    @Test
    void avoidsDuplicateDependentsInDiamondDependencyGraph() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    },
                    {
                      "path": "src/Repository.ts",
                      "type": "blob",
                      "sha": "repository-sha",
                      "size": 100
                    },
                    {
                      "path": "src/ServiceA.ts",
                      "type": "blob",
                      "sha": "service-a-sha",
                      "size": 100
                    },
                    {
                      "path": "src/ServiceB.ts",
                      "type": "blob",
                      "sha": "service-b-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("""
                        import { runA } from "./ServiceA";
                        import { runB } from "./ServiceB";
                        export const app = () => {
                            runA();
                            runB();
                        };
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/repository-sha",
                blobJson("export const load = () => 'data';")
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-a-sha",
                blobJson("""
                        import { load } from "./Repository";
                        export const runA = () => load();
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/service-b-sha",
                blobJson("""
                        import { load } from "./Repository";
                        export const runB = () => load();
                        """)
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        @SuppressWarnings("unchecked")
        Map<String, Object> impactAnalysis =
                (Map<String, Object>) result.get("impactAnalysis");

        @SuppressWarnings("unchecked")
        Map<String, Object> repositoryImpact =
                (Map<String, Object>) impactAnalysis.get("src/Repository.ts");

        @SuppressWarnings("unchecked")
        var directDependents =
                (java.util.List<String>) repositoryImpact.get("directDependents");

        @SuppressWarnings("unchecked")
        var transitiveDependents =
                (java.util.List<String>) repositoryImpact.get("transitiveDependents");

        assertEquals(
                java.util.List.of("src/ServiceA.ts", "src/ServiceB.ts"),
                directDependents
        );
        assertEquals(
                java.util.List.of("src/App.ts"),
                transitiveDependents
        );
        assertEquals(3, repositoryImpact.get("impactCount"));
        assertEquals(
                Map.of(
                        "src/ServiceA.ts", 1,
                        "src/ServiceB.ts", 1,
                        "src/App.ts", 2
                ),
                repositoryImpact.get("dependentDistances")
        );
        assertEquals(2, repositoryImpact.get("maxImpactDepth"));
        assertEquals(false, repositoryImpact.get("participatesInCycle"));

        fixture.server().verify();
    }

    @Test
    void resolvesCssImportsWithoutCountingCssAsSourceCode() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo",
                "{\"full_name\":\"acme/demo\",\"default_branch\":\"main\"}");

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                "{\"truncated\":false,\"tree\":["
                + "{\"path\":\"frontend/src/App.tsx\",\"type\":\"blob\",\"sha\":\"app-sha\",\"size\":100},"
                + "{\"path\":\"frontend/src/App.css\",\"type\":\"blob\",\"sha\":\"css-sha\",\"size\":50}"
                + "]}"
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("import './App.css';")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(1, result.get("sourceFileCount"));
        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(1, result.get("dependencyCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "internal".equals(dependency.get("kind"))
                        && "./App.css".equals(dependency.get("import"))
                        && "frontend/src/App.css".equals(dependency.get("target"))));

        fixture.server().verify();
    }

    @Test
    void mapsGitHubServerErrorToBadGateway() {
        Fixture fixture = createFixture();

        fixture.server()
                .expect(requestTo("https://api.github.com/repos/acme/demo"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}"));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());

        fixture.server().verify();
    }

    @Test
    void mapsGitHubConnectionFailureToBadGateway() {
        Fixture fixture = createFixture();

        fixture.server()
                .expect(requestTo("https://api.github.com/repos/acme/demo"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(request -> {
                    throw new IOException("Simulated GitHub connection failure");
                });

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());

        fixture.server().verify();
    }

    @Test
    void mapsInvalidBase64BlobToBadGateway() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "full_name": "acme/demo",
                  "default_branch": "main"
                }
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": [
                    {
                      "path": "src/App.ts",
                      "type": "blob",
                      "sha": "app-sha",
                      "size": 100
                    }
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                """
                {
                  "encoding": "base64",
                  "content": "A==="
                }
                """
        );

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());

        fixture.server().verify();
    }

    @Test
    void rejectsNullRepositoryMetadataAsBadGateway() {
        Fixture fixture = createFixture();

        fixture.server().expect(requestTo("https://api.github.com/repos/acme/demo"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("null", MediaType.APPLICATION_JSON));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());
        assertEquals(
                "GitHub returned invalid repository metadata.",
                exception.getReason()
        );

        fixture.server().verify();
    }


    @Test
    void rejectsNonStringDefaultBranchAsBadGateway() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"default_branch": 123}
                """);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());
        assertEquals(
                "GitHub returned invalid repository metadata.",
                exception.getReason()
        );

        fixture.server().verify();
    }


    @Test
    void rejectsBlankDefaultBranchAsBadGateway() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {
                  "default_branch": " "
                }
                """);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());
        assertEquals(
                "GitHub returned invalid repository metadata.",
                exception.getReason()
        );

        fixture.server().verify();
    }


    @Test
    void rejectsInvalidRepositoryTreeAsBadGateway() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {"truncated": false}
                """
        );

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());
        assertEquals(
                "GitHub returned an invalid repository tree.",
                exception.getReason()
        );

        fixture.server().verify();
    }


    @Test
    void rejectsNullRepositoryTreeAsBadGateway() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {"tree": null}
                """
        );

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> fixture.service().analyze("acme", "demo")
        );

        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatusCode());
        assertEquals(
                "GitHub returned an invalid repository tree.",
                exception.getReason()
        );

        fixture.server().verify();
    }


    @Test
    void ignoresInvalidAndExcludedTreeEntriesAndContinuesAnalysis() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    "invalid-entry",
                    {"path": "src/folder", "type": "tree"},
                    {"type": "blob", "sha": "missing-path"},
                    {"path": 123, "type": "blob", "sha": "invalid-path"},
                    {"path": "node_modules/ignored.ts", "type": "blob", "sha": "excluded-sha", "size": 20},
                    {"path": "src/valid.ts", "type": "blob", "sha": "valid-sha", "size": 30}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/valid-sha",
                blobJson("export const valid = true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(1, result.get("sourceFileCount"));
        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(0, result.get("skippedFileCount"));

        @SuppressWarnings("unchecked")
        var sourceFiles = (java.util.List<String>) result.get("sourceFiles");

        @SuppressWarnings("unchecked")
        var analyzedFiles = (java.util.List<String>) result.get("analyzedFiles");

        assertEquals(java.util.List.of("src/valid.ts"), sourceFiles);
        assertEquals(java.util.List.of("src/valid.ts"), analyzedFiles);

        fixture.server().verify();
    }

    @Test
    void resolvesCommonJsRequireAsInternalDependency() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/App.ts", "type": "blob", "sha": "app-sha", "size": 50},
                    {"path": "src/helper.ts", "type": "blob", "sha": "helper-sha", "size": 30}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/app-sha",
                blobJson("""
                        const helper = require("./helper");
                        export default helper;
                        """)
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/helper-sha",
                blobJson("module.exports = true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("analyzedFileCount"));
        assertEquals(0, result.get("unresolvedImportCount"));

        @SuppressWarnings("unchecked")
        var dependencies =
                (java.util.List<Map<String, Object>>) result.get("dependencies");

        assertTrue(dependencies.stream().anyMatch(dependency ->
                "internal".equals(dependency.get("kind"))
                        && "src/App.ts".equals(dependency.get("source"))
                        && "src/helper.ts".equals(dependency.get("target"))
                        && "./helper".equals(dependency.get("import"))));

        fixture.server().verify();
    }

    @Test
    void skipsSourceFileWithMissingShaAndContinuesAnalysis() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/missing.ts", "type": "blob", "size": 20},
                    {"path": "src/valid.ts", "type": "blob", "sha": "valid-sha", "size": 30}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/valid-sha",
                blobJson("export const valid = true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("sourceFileCount"));
        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(1, result.get("skippedFileCount"));

        @SuppressWarnings("unchecked")
        var analyzedFiles = (java.util.List<String>) result.get("analyzedFiles");

        assertEquals(java.util.List.of("src/valid.ts"), analyzedFiles);

        fixture.server().verify();
    }


    @Test
    void skipsBlobWithoutContentAndContinuesAnalysis() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/missing.ts", "type": "blob", "sha": "missing-sha", "size": 20},
                    {"path": "src/valid.ts", "type": "blob", "sha": "valid-sha", "size": 30}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/missing-sha",
                """
                {"encoding": "base64"}
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/valid-sha",
                blobJson("export const valid = true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("sourceFileCount"));
        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(1, result.get("skippedFileCount"));

        @SuppressWarnings("unchecked")
        var analyzedFiles = (java.util.List<String>) result.get("analyzedFiles");

        assertEquals(java.util.List.of("src/valid.ts"), analyzedFiles);

        fixture.server().verify();
    }


    @Test
    void skipsFilesExceedingMaximumSizeWithoutFetchingBlob() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/large.ts", "type": "blob", "sha": "large-sha", "size": 200001},
                    {"path": "src/valid.ts", "type": "blob", "sha": "valid-sha", "size": 30}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/valid-sha",
                blobJson("export const valid = true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("sourceFileCount"));
        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(1, result.get("skippedFileCount"));

        @SuppressWarnings("unchecked")
        var analyzedFiles = (java.util.List<String>) result.get("analyzedFiles");

        assertEquals(java.util.List.of("src/valid.ts"), analyzedFiles);

        @SuppressWarnings("unchecked")
        var sourceFiles = (java.util.List<String>) result.get("sourceFiles");

        assertEquals(java.util.List.of("src/large.ts", "src/valid.ts"), sourceFiles);

        fixture.server().verify();
    }


    @Test
    void stopsFetchingBlobsAfterMaximumAnalyzedFileCount() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        StringBuilder tree = new StringBuilder("{\"tree\":[");
        for (int i = 0; i < 101; i++) {
            if (i > 0) {
                tree.append(",");
            }

            tree.append(String.format(
                    "{\"path\":\"src/file%03d.ts\",\"type\":\"blob\","
                            + "\"sha\":\"sha-%03d\",\"size\":30}",
                    i, i
            ));
        }
        tree.append("]}");

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                tree.toString()
        );

        for (int i = 0; i < 100; i++) {
            expectJson(
                    fixture.server(),
                    "/repos/acme/demo/git/blobs/sha-" + String.format("%03d", i),
                    blobJson("export const value = true;")
            );
        }

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(101, result.get("sourceFileCount"));
        assertEquals(100, result.get("analyzedFileCount"));
        assertEquals(1, result.get("skippedFileCount"));
        assertEquals(false, result.get("truncated"));

        @SuppressWarnings("unchecked")
        var analyzedFiles = (java.util.List<String>) result.get("analyzedFiles");

        assertEquals(100, analyzedFiles.size());
        assertEquals("src/file000.ts", analyzedFiles.get(0));
        assertEquals("src/file099.ts", analyzedFiles.get(99));

        @SuppressWarnings("unchecked")
        var sourceFiles = (java.util.List<String>) result.get("sourceFiles");

        assertEquals(101, sourceFiles.size());
        assertTrue(sourceFiles.contains("src/file100.ts"));

        fixture.server().verify();
    }


    @Test
    void skipsDecodedBlobExceedingMaximumSizeAndContinuesAnalysis() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name": "acme/demo", "default_branch": "main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "tree": [
                    {"path": "src/large.ts", "type": "blob", "sha": "large-sha", "size": 30},
                    {"path": "src/valid.ts", "type": "blob", "sha": "valid-sha", "size": 30}
                  ]
                }
                """
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/large-sha",
                blobJson("x".repeat(200_001))
        );

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/blobs/valid-sha",
                blobJson("export const valid = true;")
        );

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        assertEquals(2, result.get("sourceFileCount"));
        assertEquals(1, result.get("analyzedFileCount"));
        assertEquals(1, result.get("skippedFileCount"));

        @SuppressWarnings("unchecked")
        var analyzedFiles = (java.util.List<String>) result.get("analyzedFiles");

        assertEquals(java.util.List.of("src/valid.ts"), analyzedFiles);

        fixture.server().verify();
    }


    @Test
    void detectsCyclesAndPreservesShortestImpactDistances() {
        Fixture fixture = createFixture();

        expectJson(fixture.server(), "/repos/acme/demo", """
                {"full_name":"acme/demo","default_branch":"main"}
                """);

        expectJson(
                fixture.server(),
                "/repos/acme/demo/git/trees/main?recursive=1",
                """
                {
                  "truncated": false,
                  "tree": [
                    {"path":"src/A.ts","type":"blob","sha":"a","size":100},
                    {"path":"src/B.ts","type":"blob","sha":"b","size":100},
                    {"path":"src/C.ts","type":"blob","sha":"c","size":100},
                    {"path":"src/D.ts","type":"blob","sha":"d","size":100},
                    {"path":"src/E.ts","type":"blob","sha":"e","size":100}
                  ]
                }
                """
        );

        expectJson(fixture.server(),
                "/repos/acme/demo/git/blobs/a",
                blobJson("""
                        import { b } from "./B";
                        export const a = () => b();
                        """));

        expectJson(fixture.server(),
                "/repos/acme/demo/git/blobs/b",
                blobJson("""
                        import { a } from "./A";
                        export const b = () => a();
                        """));

        expectJson(fixture.server(),
                "/repos/acme/demo/git/blobs/c",
                blobJson("""
                        import { a } from "./A";
                        import { b } from "./B";
                        export const c = () => a() + b();
                        """));

        expectJson(fixture.server(),
                "/repos/acme/demo/git/blobs/d",
                blobJson("""
                        import React from "react";
                        export const d = React;
                        """));

        expectJson(fixture.server(),
                "/repos/acme/demo/git/blobs/e",
                blobJson("""
                        import { c } from "./C";
                        export const e = () => c();
                        """));

        Map<String, Object> result =
                fixture.service().analyze("acme", "demo");

        Map<?, ?> impacts =
                (Map<?, ?>) result.get("impactAnalysis");

        Map<?, ?> a = (Map<?, ?>) impacts.get("src/A.ts");
        Map<?, ?> b = (Map<?, ?>) impacts.get("src/B.ts");
        Map<?, ?> c = (Map<?, ?>) impacts.get("src/C.ts");
        Map<?, ?> d = (Map<?, ?>) impacts.get("src/D.ts");
        Map<?, ?> e = (Map<?, ?>) impacts.get("src/E.ts");

        assertEquals(true, a.get("participatesInCycle"));
        assertEquals(true, b.get("participatesInCycle"));
        assertEquals(false, c.get("participatesInCycle"));
        assertEquals(false, d.get("participatesInCycle"));
        assertEquals(false, e.get("participatesInCycle"));

        assertEquals(
                List.of("src/B.ts", "src/C.ts"),
                a.get("directDependents")
        );
        assertEquals(
                List.of("src/E.ts"),
                a.get("transitiveDependents")
        );
        assertEquals(
                Map.of("src/B.ts", 1, "src/C.ts", 1, "src/E.ts", 2),
                a.get("dependentDistances")
        );
        assertEquals(3, a.get("impactCount"));
        assertEquals(2, a.get("maxImpactDepth"));

        assertEquals(
                Map.of("src/A.ts", 1, "src/C.ts", 1, "src/E.ts", 2),
                b.get("dependentDistances")
        );

        assertEquals(
                Map.of("src/E.ts", 1),
                c.get("dependentDistances")
        );

        for (Map<?, ?> isolated : List.of(d, e)) {
            assertEquals(Map.of(), isolated.get("dependentDistances"));
            assertEquals(0, isolated.get("maxImpactDepth"));
            assertEquals(0, isolated.get("impactCount"));
        }

        fixture.server().verify();
    }

}
