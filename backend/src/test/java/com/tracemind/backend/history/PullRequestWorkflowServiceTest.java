package com.tracemind.backend.history;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.tracemind.backend.analysis.PullRequestIntelligenceService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PullRequestWorkflowServiceTest {

    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);
    private static final String NEXT_HEAD = "c".repeat(40);

    private final UUID workspace = UUID.randomUUID();

    private PullRequestIntelligenceService intelligence;
    private AnalysisReportService history;
    private AnalysisReportComparisonService comparison;
    private PullRequestWorkflowService workflow;

    @BeforeEach
    void setup() {
        intelligence = mock(PullRequestIntelligenceService.class);
        history = mock(AnalysisReportService.class);
        comparison = mock(AnalysisReportComparisonService.class);

        workflow = new PullRequestWorkflowService(
                intelligence, history, comparison);
    }

    private Map<String, Object> report(
            String repository, int number,
            String base, String head) {

        return Map.of(
                "repository", repository,
                "analysisType", "PULL_REQUEST_INTELLIGENCE",
                "reportVersion", "1.0",
                "pullRequest", Map.of(
                        "number", number,
                        "baseSha", base,
                        "headSha", head));
    }

    private AnalysisReport stored(
            UUID workspaceId, int number,
            String base, String head) {

        return new AnalysisReport(
                workspaceId,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository",
                null, base, head, number,
                "1.0", "{}");
    }

    @Test
    void analyzesOnceAndPersistsReport() {

        var payload = report(
                "owner/repository", 42, BASE, HEAD);

        var saved = stored(workspace, 42, BASE, HEAD);

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenReturn(payload);

        when(history.save(
                workspace,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository",
                null, BASE, HEAD, 42, "1.0", payload))
                .thenReturn(saved);

        var result = workflow.analyzeAndSave(
                workspace, "owner", "repository", 42, true);

        assertEquals("SAVED", result.get("status"));
        assertEquals(saved.getId(), result.get("reportId"));
        assertEquals(BASE, result.get("baseSha"));
        assertEquals(HEAD, result.get("headSha"));
        assertEquals(true, result.get("advisoryOnly"));

        verify(intelligence, times(1)).analyze(
                "owner", "repository", 42, true);

        verify(history, times(1)).save(
                workspace,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository",
                null, BASE, HEAD, 42, "1.0", payload);
    }

    @Test
    void rejectsInvalidPullRequestNumber() {

        assertThrows(IllegalArgumentException.class,
                () -> workflow.analyzeAndSave(
                        workspace, "owner", "repository", 0, false));

        verifyNoInteractions(intelligence, history);
    }

    @Test
    void rejectsInvalidRepository() {

        assertThrows(IllegalArgumentException.class,
                () -> workflow.analyzeAndSave(
                        workspace, "owner", "..", 42, false));

        verifyNoInteractions(intelligence, history);
    }

    @Test
    void rejectsMissingWorkspace() {

        assertThrows(NullPointerException.class,
                () -> workflow.analyzeAndSave(
                        null, "owner", "repository", 42, false));

        verifyNoInteractions(intelligence, history);
    }

    @Test
    void rejectsRepositoryMismatch() {

        when(intelligence.analyze(
                "owner", "repository", 42, false))
                .thenReturn(report(
                        "other/repository", 42, BASE, HEAD));

        assertThrows(IllegalStateException.class,
                () -> workflow.analyzeAndSave(
                        workspace, "owner", "repository", 42, false));

        verifyNoInteractions(history);
    }

    @Test
    void rejectsPullRequestNumberMismatch() {

        when(intelligence.analyze(
                "owner", "repository", 42, false))
                .thenReturn(report(
                        "owner/repository", 43, BASE, HEAD));

        assertThrows(IllegalStateException.class,
                () -> workflow.analyzeAndSave(
                        workspace, "owner", "repository", 42, false));

        verifyNoInteractions(history);
    }

    @Test
    void rejectsInvalidRevisionMetadata() {

        when(intelligence.analyze(
                "owner", "repository", 42, false))
                .thenReturn(report(
                        "owner/repository", 42, "main", HEAD));

        assertThrows(IllegalStateException.class,
                () -> workflow.analyzeAndSave(
                        workspace, "owner", "repository", 42, false));

        verifyNoInteractions(history);
    }

    @Test
    void doesNotPersistFailedAnalysis() {

        when(intelligence.analyze(
                "owner", "repository", 42, false))
                .thenThrow(new IllegalStateException(
                        "Analysis failed"));

        assertThrows(IllegalStateException.class,
                () -> workflow.analyzeAndSave(
                        workspace, "owner", "repository", 42, false));

        verifyNoInteractions(history);
    }

    @Test
    void comparesDifferentHeadRevisions() {

        var previous = stored(workspace, 42, BASE, HEAD);
        var current = stored(workspace, 42, BASE, NEXT_HEAD);

        when(history.find(workspace, previous.getId()))
                .thenReturn(Optional.of(previous));

        when(history.find(workspace, current.getId()))
                .thenReturn(Optional.of(current));

        when(comparison.compare(
                workspace, previous.getId(), current.getId()))
                .thenReturn(Map.of("advisoryOnly", true));

        var result = workflow.compareRevisions(
                workspace, previous.getId(), current.getId());

        assertEquals(true, result.get("sameBaseRevision"));
        assertEquals(true, result.get("headRevisionChanged"));
        assertEquals(42, result.get("pullRequestNumber"));
    }

    @Test
    void rejectsDifferentBaseRevisions() {

        var previous = stored(workspace, 42, BASE, HEAD);
        var current = stored(
                workspace, 42, NEXT_HEAD, HEAD);

        when(history.find(workspace, previous.getId()))
                .thenReturn(Optional.of(previous));

        when(history.find(workspace, current.getId()))
                .thenReturn(Optional.of(current));

        assertThrows(IllegalArgumentException.class,
                () -> workflow.compareRevisions(
                        workspace, previous.getId(), current.getId()));

        verifyNoInteractions(comparison);
    }

    @Test
    void rejectsDifferentPullRequests() {

        var previous = stored(workspace, 42, BASE, HEAD);
        var current = stored(workspace, 43, BASE, NEXT_HEAD);

        when(history.find(workspace, previous.getId()))
                .thenReturn(Optional.of(previous));

        when(history.find(workspace, current.getId()))
                .thenReturn(Optional.of(current));

        assertThrows(IllegalArgumentException.class,
                () -> workflow.compareRevisions(
                        workspace, previous.getId(), current.getId()));

        verifyNoInteractions(comparison);
    }

    @Test
    void rejectsReportsOutsideWorkspace() {

        UUID previousId = UUID.randomUUID();
        UUID currentId = UUID.randomUUID();

        when(history.find(workspace, previousId))
                .thenReturn(Optional.empty());

        assertThrows(java.util.NoSuchElementException.class,
                () -> workflow.compareRevisions(
                        workspace, previousId, currentId));

        verifyNoInteractions(comparison);
    }
}
