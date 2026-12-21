package com.tracemind.backend.history;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class AnalysisReportServiceTest {

    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);

    @Autowired
    private AnalysisReportService service;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ObjectMapper mapper;

    private AnalysisReport save(UUID workspace, String repository) {
        return service.save(
                workspace,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                repository,
                null,
                BASE,
                HEAD,
                42,
                "1.0",
                Map.of(
                        "repository", repository,
                        "reportVersion", "1.0",
                        "analysisType", "PULL_REQUEST_INTELLIGENCE",
                        "pullRequest", Map.of(
                                "number", 42,
                                "baseSha", BASE,
                                "headSha", HEAD),
                        "riskScore", 10,
                        "riskLevel", "LOW"));
    }

    @Test
    void persistsAndRetrievesReport() {
        UUID workspace = UUID.randomUUID();

        var saved = save(workspace, "ExpressJS/Express");

        entityManager.flush();
        entityManager.clear();

        var found = service.find(workspace, saved.getId())
                .orElseThrow();

        assertEquals(saved.getId(), found.getId());
        assertEquals(workspace, found.getWorkspaceId());
        assertEquals("expressjs/express", found.getRepository());
        assertEquals(BASE, found.getBaseSha());
        assertEquals(HEAD, found.getHeadSha());
        assertEquals(42, found.getPullRequestNumber());
        assertEquals("1.0", found.getReportVersion());
        assertNotNull(found.getCreatedAt());

        assertEquals(10, mapper.readTree(found.getReportJson())
                .get("riskScore").asInt());
    }

    @Test
    void preventsCrossWorkspaceRetrieval() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        var saved = save(owner, "expressjs/express");

        entityManager.flush();
        entityManager.clear();

        assertTrue(service.find(other, saved.getId()).isEmpty());
        assertTrue(service.find(owner, saved.getId()).isPresent());
    }

    @Test
    void isolatesWorkspaceHistory() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        save(first, "expressjs/express");
        save(second, "expressjs/express");

        assertEquals(1, service.list(first, null, 0, 10)
                .getTotalElements());

        assertEquals(1, service.list(second, null, 0, 10)
                .getTotalElements());
    }

    @Test
    void filtersByNormalizedRepository() {
        UUID workspace = UUID.randomUUID();

        save(workspace, "expressjs/express");
        save(workspace, "octocat/Hello-World");

        var result = service.list(
                workspace, "EXPRESSJS/EXPRESS", 0, 10);

        assertEquals(1, result.getTotalElements());
        assertEquals("expressjs/express",
                result.getContent().getFirst().getRepository());
    }

    @Test
    void supportsBoundedPagination() {
        UUID workspace = UUID.randomUUID();

        save(workspace, "expressjs/express");
        save(workspace, "expressjs/express");
        save(workspace, "expressjs/express");

        var first = service.list(workspace, null, 0, 2);
        var second = service.list(workspace, null, 1, 2);

        assertEquals(3, first.getTotalElements());
        assertEquals(2, first.getNumberOfElements());
        assertEquals(1, second.getNumberOfElements());

        assertFalse(first.getContent().stream().anyMatch(
                item -> item.getId().equals(
                        second.getContent().getFirst().getId())));
    }

    @Test
    void rejectsInvalidPagination() {
        UUID workspace = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> service.list(workspace, null, -1, 10));

        assertThrows(IllegalArgumentException.class,
                () -> service.list(workspace, null, 0, 51));

        assertThrows(IllegalArgumentException.class,
                () -> service.list(workspace, null, 0, 0));

        assertThrows(IllegalArgumentException.class,
                () -> service.list(workspace, null, 1001, 10));
    }

    @Test
    void rejectsInvalidRepository() {
        assertThrows(IllegalArgumentException.class,
                () -> save(UUID.randomUUID(), "owner/.."));
    }

    @Test
    void rejectsInvalidCommitSha() {
        assertThrows(IllegalArgumentException.class,
                () -> service.save(
                        UUID.randomUUID(),
                        AnalysisType.CHANGE_RISK,
                        "owner/repository",
                        null,
                        "invalid-sha",
                        HEAD,
                        null,
                        "1.0",
                        Map.of("riskScore", 0)));
    }

    @Test
    void rejectsMissingPullRequestNumber() {
        assertThrows(IllegalArgumentException.class,
                () -> service.save(
                        UUID.randomUUID(),
                        AnalysisType.PULL_REQUEST_INTELLIGENCE,
                        "owner/repository",
                        null,
                        BASE,
                        HEAD,
                        null,
                        "1.0",
                        Map.of("riskScore", 0)));
    }

    @Test
    void rejectsOversizedReport() {
        assertThrows(IllegalArgumentException.class,
                () -> service.save(
                        UUID.randomUUID(),
                        AnalysisType.REPOSITORY_INTELLIGENCE,
                        "owner/repository",
                        "main",
                        null,
                        null,
                        null,
                        "1.0",
                        Map.of(
                                "repository", "owner/repository",
                                "reportVersion", "1.0",
                                "analyzedRef", "main",
                                "data", "x".repeat(2 * 1024 * 1024))));
    }

    @Test
    void rejectsEmptyReport() {
        assertThrows(IllegalArgumentException.class,
                () -> service.save(
                        UUID.randomUUID(),
                        AnalysisType.REPOSITORY_INTELLIGENCE,
                        "owner/repository",
                        "main",
                        null,
                        null,
                        null,
                        "1.0",
                        Map.of()));
    }

    @Test
    void returnsEmptyForUnknownReport() {
        assertTrue(service.find(
                UUID.randomUUID(),
                UUID.randomUUID()).isEmpty());
    }

    @Test
    void returnsLightweightHistoryMetadata() {
        UUID workspace = UUID.randomUUID();
        var saved = save(workspace, "expressjs/express");

        entityManager.flush();
        entityManager.clear();

        AnalysisReportSummary summary = service
                .list(workspace, null, 0, 10)
                .getContent().getFirst();

        assertEquals(saved.getId(), summary.getId());
        assertEquals(saved.getRepository(), summary.getRepository());
        assertEquals(saved.getAnalysisType(), summary.getAnalysisType());
        assertEquals(saved.getBaseSha(), summary.getBaseSha());
        assertEquals(saved.getHeadSha(), summary.getHeadSha());
        assertEquals(saved.getPullRequestNumber(),
                summary.getPullRequestNumber());
        assertEquals(saved.getReportVersion(),
                summary.getReportVersion());
        assertNotNull(summary.getCreatedAt());
    }



    @org.springframework.beans.factory.annotation.Autowired
    private AnalysisReportComparisonService comparisonService;

    @org.junit.jupiter.api.Test
    void comparesPersistedReportsWithinWorkspace() {

        java.util.UUID workspace = java.util.UUID.randomUUID();

        AnalysisReport previous = service.save(
                workspace,
                AnalysisType.CHANGE_RISK,
                "owner/repository",
                null, BASE, HEAD, null, "1.0",
                java.util.Map.of(
                        "repository", "owner/repository",
                        "base", BASE,
                        "head", HEAD,
                        "riskScore", 10,
                        "riskLevel", "LOW",
                        "findingCount", 1));

        AnalysisReport current = service.save(
                workspace,
                AnalysisType.CHANGE_RISK,
                "owner/repository",
                null, BASE, HEAD, null, "1.0",
                java.util.Map.of(
                        "repository", "owner/repository",
                        "base", BASE,
                        "head", HEAD,
                        "riskScore", 0,
                        "riskLevel", "LOW",
                        "findingCount", 0));

        var result = comparisonService.compare(
                workspace, previous.getId(), current.getId());

        var metrics = (java.util.Map<?, ?>)
                result.get("metrics");

        var score = (java.util.Map<?, ?>)
                metrics.get("riskScore");

        org.junit.jupiter.api.Assertions.assertEquals(
                -10L, score.get("delta"));

        org.junit.jupiter.api.Assertions.assertThrows(
                java.util.NoSuchElementException.class,
                () -> comparisonService.compare(
                        java.util.UUID.randomUUID(),
                        previous.getId(), current.getId()));
    }



    @org.junit.jupiter.api.Test
    void filtersPullRequestHistory() {

        var workspace = java.util.UUID.randomUUID();
        var otherWorkspace = java.util.UUID.randomUUID();

        var expected = savePrHistory(
                workspace, "owner/repository", 42);

        savePrHistory(workspace, "owner/repository", 43);
        savePrHistory(workspace, "owner/another", 42);
        savePrHistory(otherWorkspace, "owner/repository", 42);

        var result = service.listPullRequestHistory(
                workspace, "OWNER/REPOSITORY", 42, 0, 10);

        org.junit.jupiter.api.Assertions.assertEquals(
                1L, result.getTotalElements());

        org.junit.jupiter.api.Assertions.assertEquals(
                expected.getId(),
                result.getContent().getFirst().getId());
    }

    private AnalysisReport savePrHistory(
            java.util.UUID workspace,
            String repository,
            int number) {

        return service.save(
                workspace,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                repository,
                null, BASE, HEAD, number, "1.0",
                java.util.Map.of(
                        "repository", repository,
                        "reportVersion", "1.0",
                        "analysisType", "PULL_REQUEST_INTELLIGENCE",
                        "pullRequest", java.util.Map.of(
                                "number", number,
                                "baseSha", BASE,
                                "headSha", HEAD)));
    }

}
