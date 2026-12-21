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

class RepositoryIntelligenceIntegrationTest {

    @Test
    void generatesIntelligenceFromRealAnalysisServices() {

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
                        // TODO: review this method\n                        System.out.println("hello");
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

        RepositoryEvidenceService evidenceService =
                new RepositoryEvidenceService(
                        factory,
                        new GitHubAnalysisService(),
                        new RepositoryStructureService(),
                        new CodeAnalysisService(),
                        new DependencyAnalysisService()
                );

        RepositoryIntelligenceService intelligence =
                new RepositoryIntelligenceService(evidenceService);

        var report = intelligence.analyze(
                "example", "project", null);

        assertEquals("example/project", report.get("repository"));
        assertEquals("main", report.get("analyzedRef"));
        assertEquals("tree123", report.get("treeSha"));
        assertEquals("DETERMINISTIC", report.get("analysisMode"));
        assertEquals(1, report.get("blobRequestCount"));

        var architecture =
                (java.util.Map<?, ?>) report.get("architecture");

        var health =
                (java.util.Map<?, ?>) report.get("repositoryHealth");

        var technology =
                (java.util.Map<?, ?>) report.get("technologyStack");

        assertEquals(1, architecture.get("fileCount"));
        assertEquals(1, health.get("codeAnalyzedFileCount"));
        assertEquals(1, health.get("dependencyAnalyzedFileCount"));
        assertEquals(2, health.get("findingCount"));

        assertNotNull(health.get("riskScore"));
        assertNotNull(health.get("riskLevel"));
        assertNotNull(health.get("severityCounts"));

        assertEquals(
                150,
                ((java.util.Map<?, ?>)
                        technology.get("repositoryLanguages"))
                        .get("Java")
        );

        var debt = (java.util.List<?>) report.get("technicalDebt");

        assertEquals(2, debt.size());

        assertEquals(
                2,
                ((java.util.List<?>) report.get("recommendations"))
                        .size()
        );

        server.verify();
    }
}
