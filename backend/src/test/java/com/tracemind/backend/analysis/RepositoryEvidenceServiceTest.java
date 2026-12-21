package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RepositoryEvidenceServiceTest {

    private final RepositorySnapshotFactory factory =
            mock(RepositorySnapshotFactory.class);

    private final RepositorySnapshot snapshot =
            mock(RepositorySnapshot.class);

    private final GitHubAnalysisService metadata =
            mock(GitHubAnalysisService.class);

    private final RepositoryStructureService structure =
            mock(RepositoryStructureService.class);

    private final CodeAnalysisService code =
            mock(CodeAnalysisService.class);

    private final DependencyAnalysisService dependency =
            mock(DependencyAnalysisService.class);

    private final RepositoryEvidenceService service =
            new RepositoryEvidenceService(
                    factory, metadata, structure, code, dependency
            );

    @BeforeEach
    void setUp() {
        when(factory.create("example", "project", null))
                .thenReturn(snapshot);

        when(snapshot.defaultBranch()).thenReturn("main");
        when(snapshot.analyzedRef()).thenReturn("main");
        when(snapshot.treeSha()).thenReturn("tree123");

        doReturn(Map.of("truncated", false))
                .when(snapshot).tree();

        when(metadata.analyzeRepository(snapshot))
                .thenReturn(Map.of("fullName", "example/project"));

        when(structure.getRepositoryStructure(snapshot))
                .thenReturn(Map.of("fileCount", 10));

        when(code.analyze(snapshot))
                .thenReturn(Map.of(
                        "findingCount", 2,
                        "skippedFileCount", 0,
                        "truncated", false
                ));

        when(dependency.analyze(snapshot))
                .thenReturn(Map.of(
                        "dependencyCount", 5,
                        "skippedFileCount", 0,
                        "truncated", false
                ));
    }

    @Test
    void aggregatesAllFourEvidenceSections() {
        var result = service.collect("example", "project", null);
        var coverage = (Map<?, ?>) result.get("coverage");

        assertEquals("example/project", result.get("repository"));
        assertEquals("main", result.get("analyzedRef"));
        assertEquals("tree123", result.get("treeSha"));

        assertEquals("AVAILABLE", coverage.get("metadata"));
        assertEquals("AVAILABLE", coverage.get("structure"));
        assertEquals("AVAILABLE", coverage.get("codeAnalysis"));
        assertEquals("AVAILABLE", coverage.get("dependencyAnalysis"));

        assertEquals(2,
                ((Map<?, ?>) result.get("codeAnalysis"))
                        .get("findingCount"));

        verify(factory, times(1))
                .create("example", "project", null);

        verify(metadata).analyzeRepository(snapshot);
        verify(structure).getRepositoryStructure(snapshot);
        verify(code).analyze(snapshot);
        verify(dependency).analyze(snapshot);
    }

    @Test
    void reportsPartialAnalysisCoverage() {
        when(code.analyze(snapshot))
                .thenReturn(Map.of(
                        "skippedFileCount", 3,
                        "truncated", false
                ));

        when(dependency.analyze(snapshot))
                .thenReturn(Map.of("truncated", true));

        var result = service.collect("example", "project", null);
        var coverage = (Map<?, ?>) result.get("coverage");

        assertEquals("PARTIAL", coverage.get("codeAnalysis"));
        assertEquals("PARTIAL", coverage.get("dependencyAnalysis"));
        assertEquals("AVAILABLE", coverage.get("metadata"));
    }

    @Test
    void isolatesIndividualAnalysisFailures() {
        when(code.analyze(snapshot))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Upstream failure"
                ));

        var result = service.collect("example", "project", null);
        var coverage = (Map<?, ?>) result.get("coverage");

        assertEquals("UNAVAILABLE", coverage.get("codeAnalysis"));
        assertEquals(Map.of(), result.get("codeAnalysis"));
        assertEquals("AVAILABLE", coverage.get("dependencyAnalysis"));

        verify(dependency).analyze(snapshot);
    }

    @Test
    void exposesSnapshotCoverageLimitations() {
        when(snapshot.blobRequestCount()).thenReturn(130);
        when(snapshot.blobBudgetExhausted()).thenReturn(true);

        doReturn(Map.of("truncated", true))
                .when(snapshot).tree();

        var result = service.collect("example", "project", null);

        assertEquals(130, result.get("blobRequestCount"));
        assertEquals(true, result.get("blobBudgetExhausted"));
        assertEquals(true, result.get("treeTruncated"));

        var coverage = (Map<?, ?>) result.get("coverage");

        assertEquals("PARTIAL", coverage.get("structure"));
        assertEquals("PARTIAL", coverage.get("codeAnalysis"));
        assertEquals("PARTIAL", coverage.get("dependencyAnalysis"));
        assertEquals("AVAILABLE", coverage.get("metadata"));
    }

    @Test
    void propagatesMandatorySnapshotFailure() {
        when(factory.create("example", "project", null))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository not found"
                ));

        var ex = assertThrows(
                ResponseStatusException.class,
                () -> service.collect("example", "project", null)
        );

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());

        verifyNoInteractions(metadata, structure, code, dependency);
    }
}
