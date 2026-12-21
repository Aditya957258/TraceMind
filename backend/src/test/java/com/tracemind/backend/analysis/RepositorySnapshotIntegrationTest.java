package com.tracemind.backend.analysis;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class RepositorySnapshotIntegrationTest {

    @Test
    void sharesOneSnapshotAcrossAllFourServices() {

        String base =
                "https://api.github.com/repos/example/project";

        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://api.github.com");

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        String source = """
                package example;

                public class App {
                    public void run() {
                        System.out.println("hello");
                    }
                }
                """;

        String encoded = Base64.getEncoder().encodeToString(
                source.getBytes(StandardCharsets.UTF_8)
        );

        server.expect(requestTo(base))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess(
                        """
                        {
                          "full_name": "example/project",
                          "default_branch": "main"
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo(
                base + "/git/trees/main?recursive=1"))
                .andRespond(withSuccess(
                        """
                        {
                          "sha": "tree123",
                          "truncated": false,
                          "tree": [
                            {
                              "path": "src/App.java",
                              "type": "blob",
                              "sha": "blob123",
                              "size": 150
                            }
                          ]
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo(base + "/languages"))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess(
                        """
                        {"Java": 150}
                        """,
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo(
                base + "/git/blobs/blob123"))
                .andRespond(withSuccess(
                        """
                        {"content": "%s"}
                        """.formatted(encoded),
                        MediaType.APPLICATION_JSON
                ));

        RepositorySnapshotFactory factory =
                new RepositorySnapshotFactory(builder, "test-token");

        RepositorySnapshot snapshot =
                factory.create("example", "project", null);

        var metadata = new GitHubAnalysisService()
                .analyzeRepository(snapshot);

        var structure = new RepositoryStructureService()
                .getRepositoryStructure(snapshot);

        assertEquals("example/project", metadata.get("fullName"));
        assertEquals("main", structure.get("defaultBranch"));
        assertEquals(1, structure.get("fileCount"));

        assertEquals(
                150,
                ((java.util.Map<?, ?>) metadata.get("languages")).get("Java")
        );

        CodeAnalysisService codeService =
                new CodeAnalysisService();

        DependencyAnalysisService dependencyService =
                new DependencyAnalysisService();

        var code = codeService.analyze(snapshot);
        var dependencies = dependencyService.analyze(snapshot);

        assertEquals("example/project", code.get("repository"));
        assertEquals("example/project", dependencies.get("repository"));

        assertEquals(1, code.get("analyzedFileCount"));
        assertEquals(1, dependencies.get("analyzedFileCount"));

        assertEquals(
                code.get("analyzedFiles"),
                dependencies.get("analyzedFiles")
        );

        assertEquals("main", dependencies.get("analyzedRef"));

        server.verify();
    }
}
