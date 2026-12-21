package com.tracemind.backend.analysis;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PullRequestIntelligenceServiceTest {

    private AiPullRequestReviewerService aiReviewer;
    private PullRequestCheckEvidenceService checkEvidenceService;


    private static final String BASE = "a".repeat(40);
    private static final String HEAD = "b".repeat(40);

    private PullRequestEvidenceService evidenceService;
    private ChangeRiskAnalysisService riskService;
    private RepositorySnapshotFactory snapshotFactory;
    private PullRequestIntelligenceService service;

    @BeforeEach
    void setUp() {
        evidenceService = mock(PullRequestEvidenceService.class);
        riskService = mock(ChangeRiskAnalysisService.class);
        snapshotFactory = mock(RepositorySnapshotFactory.class);

        aiReviewer = mock(AiPullRequestReviewerService.class);
        checkEvidenceService =
                mock(PullRequestCheckEvidenceService.class);

        service = new PullRequestIntelligenceService(
                evidenceService,
                riskService,
                snapshotFactory,
                new PullRequestReviewService(
                        new PullRequestReviewEvidenceCatalog(),
                        aiReviewer),
                checkEvidenceService,
                new MergeReadinessService()
        );
    }

    private PullRequestEvidenceService.Evidence evidence(
            boolean complete) {

        List<Map<?, ?>> files = List.of(Map.of(
                "filename", "src/App.ts",
                "status", "modified",
                "patch", "RAW_PATCH_MUST_NOT_BE_EXPOSED"
        ));

        return new PullRequestEvidenceService.Evidence(
                "acme/demo",
                7,
                "Improve application",
                "open",
                false,
                BASE,
                HEAD,
                complete ? 1 : 350,
                files,
                complete,
                false,
                true,
                "clean",
                true
        );
    }

    private void prepare(
            boolean complete,
            boolean graphComplete) {

        var evidence = evidence(complete);

        when(evidenceService.collect("acme", "demo", 7))
                .thenReturn(evidence);

        when(checkEvidenceService.collect("acme", "demo", HEAD))
                .thenReturn(Map.of(
                        "headSha", HEAD,
                        "status", "PASSED",
                        "coverageComplete", true));

        when(riskService.analyzePublicEvidence(
                "acme",
                "demo",
                BASE,
                HEAD,
                "PULL_REQUEST",
                evidence.files(),
                snapshotFactory
        )).thenReturn(Map.of(
                "riskScore", 10,
                "riskLevel", "LOW",
                "findings", List.of(),
                "aiAnalysis", Map.of("status", "COMPLETED"),
                "changedFileCount", 1,
                "patchCoverage", Map.of(
                        "status", "COMPLETE"
                ),
                "dependencyImpact", Map.of(
                        "status", "AVAILABLE",
                        "graphCoverageComplete", graphComplete,
                        "changedFileCoverageComplete", true
                ),
                "testImpact", Map.of(
                        "status",
                        graphComplete ? "AVAILABLE" : "PARTIAL",
                        "candidateTestCount", 1,
                        "recommendedTestCount", 1,
                        "changedFileCoverageComplete", true,
                        "recommendedTests", List.of(Map.of(
                                "file", "src/App.test.ts",
                                "priority", 4,
                                "reasons", List.of("NAMING_MATCH"),
                                "relatedChangedFiles",
                                List.of("src/App.ts")
                        ))
                )
        ));
    }

    @Test
    void combinesEvidenceAndRiskAnalysis() {

        prepare(true, true);

        Map<String, Object> result =
                service.analyze("acme", "demo", 7);

        assertEquals("acme/demo", result.get("repository"));
        assertEquals("1.0", result.get("reportVersion"));

        assertEquals(
                "PULL_REQUEST_INTELLIGENCE",
                result.get("analysisType")
        );

        Map<?, ?> pr = (Map<?, ?>) result.get("pullRequest");

        assertEquals(7, pr.get("number"));
        assertEquals(BASE, pr.get("baseSha"));
        assertEquals(HEAD, pr.get("headSha"));
        assertEquals("open", pr.get("state"));
        assertEquals(false, pr.get("draft"));

        Map<?, ?> risk = (Map<?, ?>) result.get("changeRisk");

        assertEquals(10, risk.get("riskScore"));

        verify(evidenceService).collect("acme", "demo", 7);

        verify(riskService).analyzePublicEvidence(
                "acme", "demo", BASE, HEAD,
                "PULL_REQUEST",
                evidence(true).files(),
                snapshotFactory
        );

        verifyNoMoreInteractions(riskService);
    }

    @Test
    void reportsIncompleteChangedFileCoverage() {

        prepare(false, true);

        var result = service.analyze("acme", "demo", 7);

        Map<?, ?> coverage = (Map<?, ?>) result.get("coverage");

        assertEquals(
                350,
                coverage.get("reportedChangedFileCount")
        );

        assertEquals(
                1,
                coverage.get("retrievedChangedFileCount")
        );

        assertEquals(
                false,
                coverage.get("fileCoverageComplete")
        );

        assertTrue(
                result.get("limitations").toString()
                        .contains("Changed-file retrieval is incomplete")
        );
    }

    @Test
    void reportsIncompleteDependencyGraph() {

        prepare(true, false);

        var result = service.analyze("acme", "demo", 7);

        assertTrue(
                result.get("limitations").toString()
                        .contains("Dependency graph coverage is incomplete")
        );
    }

    @Test
    void doesNotExposeRawPatchEvidence() {

        prepare(true, true);

        var result = service.analyze("acme", "demo", 7);

        assertFalse(
                result.toString()
                        .contains("RAW_PATCH_MUST_NOT_BE_EXPOSED")
        );
    }

    @Test
    void doesNotAnalyzeWhenEvidenceRetrievalFails() {

        when(evidenceService.collect("acme", "demo", 7))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Pull request not found."
                ));

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> service.analyze("acme", "demo", 7)
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                exception.getStatusCode()
        );

        verifyNoInteractions(riskService);
        verifyNoInteractions(snapshotFactory);
        verifyNoInteractions(checkEvidenceService);
    }

    @Test
    void exposesTestImpactAtReportLevel() {
        prepare(true, true);

        var result = service.analyze("acme", "demo", 7);

        Map<?, ?> testImpact =
                (Map<?, ?>) result.get("testImpact");

        assertEquals("AVAILABLE", testImpact.get("status"));
        assertEquals(1, testImpact.get("recommendedTestCount"));
        assertEquals(true,
                testImpact.get("changedFileCoverageComplete"));

        List<?> tests =
                (List<?>) testImpact.get("recommendedTests");

        Map<?, ?> test = (Map<?, ?>) tests.getFirst();

        assertEquals("src/App.test.ts", test.get("file"));

        Map<?, ?> risk =
                (Map<?, ?>) result.get("changeRisk");

        assertFalse(risk.containsKey("testImpact"));
    }

    @Test
    void marksTestImpactPartialWhenChangedFilesAreIncomplete() {
        prepare(false, true);

        var result = service.analyze("acme", "demo", 7);

        Map<?, ?> impact =
                (Map<?, ?>) result.get("testImpact");

        assertEquals("PARTIAL", impact.get("status"));
        assertEquals(false,
                impact.get("changedFileCoverageComplete"));

        assertEquals(1, impact.get("recommendedTestCount"));

        assertTrue(result.get("limitations").toString()
                .contains("Test impact evidence is incomplete"));
    }

    @Test
    void preservesPartialTestImpactFromDependencyAnalysis() {
        prepare(true, false);

        var result = service.analyze("acme", "demo", 7);

        Map<?, ?> impact =
                (Map<?, ?>) result.get("testImpact");

        assertEquals("PARTIAL", impact.get("status"));
        assertEquals(true,
                impact.get("changedFileCoverageComplete"));
    }

    @Test
    void controllerReturnsNoStoreResponse() {

        prepare(true, true);

        var controller =
                new PullRequestIntelligenceController(service);

        var response = controller.analyze("acme", "demo", 7);

        assertEquals(HttpStatus.OK, response.getStatusCode());

        assertEquals(
                "no-store",
                response.getHeaders().getCacheControl()
        );

        assertNotNull(response.getBody());
    }

    @Test
    void controllerReleasesPermitAfterFailure() {

        prepare(true, true);

        var controller =
                new PullRequestIntelligenceController(service);

        when(evidenceService.collect("acme", "demo", 8))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Pull request not found."
                ));

        assertThrows(
                ResponseStatusException.class,
                () -> controller.analyze("acme", "demo", 8)
        );

        var response = controller.analyze("acme", "demo", 7);

        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void includesDeterministicReviewByDefault() {

        prepare(true, true);

        var result = service.analyze("acme", "demo", 7);

        var review = (Map<?, ?>) result.get("review");

        assertNotNull(review);
        assertEquals("DETERMINISTIC",
                review.get("analysisMode"));

        var ai = (Map<?, ?>) review.get("aiAnalysis");

        assertEquals("NOT_REQUESTED", ai.get("status"));

        verifyNoInteractions(aiReviewer);
    }

    @Test
    void controllerForwardsAiReviewOption() {

        prepare(true, true);

        when(aiReviewer.analyze(
                org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(
                    new AiPullRequestReviewerService.AnalysisResult(
                            "FAILED", List.of(), 0, 0));

        var controller =
                new PullRequestIntelligenceController(service);

        var response =
                controller.analyze("acme", "demo", 7, true);

        assertEquals(HttpStatus.OK, response.getStatusCode());

        var review = (Map<?, ?>)
                response.getBody().get("review");

        assertNotNull(review);

        var ai = (Map<?, ?>) review.get("aiAnalysis");

        assertEquals("FAILED", ai.get("status"));

        assertEquals("DETERMINISTIC",
                review.get("analysisMode"));

        verify(aiReviewer).analyze(
                org.mockito.ArgumentMatchers.anyList());
    }


    @Test
    void exposesMergeMetadataAndReadiness() {

        prepare(true, true);

        var result = service.analyze("acme", "demo", 7);

        var pr = (Map<?, ?>) result.get("pullRequest");
        var ci = (Map<?, ?>) result.get("ciChecks");
        var readiness = (Map<?, ?>) result.get("mergeReadiness");

        assertEquals(false, pr.get("merged"));
        assertEquals(true, pr.get("mergeable"));
        assertEquals("clean", pr.get("mergeableState"));
        assertEquals(true, pr.get("draftStatusKnown"));

        assertEquals(HEAD, ci.get("headSha"));
        assertEquals("PASSED", ci.get("status"));

        assertEquals("READY_FOR_REVIEW",
                readiness.get("status"));

        assertEquals(true, readiness.get("advisoryOnly"));
        assertEquals(false, readiness.get("approvalsVerified"));

        verify(checkEvidenceService)
                .collect("acme", "demo", HEAD);

        verifyNoMoreInteractions(checkEvidenceService);
    }

    @Test
    void failedCiChecksBlockReadiness() {

        prepare(true, true);

        when(checkEvidenceService.collect("acme", "demo", HEAD))
                .thenReturn(Map.of(
                        "headSha", HEAD,
                        "status", "FAILED",
                        "coverageComplete", true));

        var result = service.analyze("acme", "demo", 7);

        var readiness = (Map<?, ?>) result.get("mergeReadiness");

        assertEquals("BLOCKED", readiness.get("status"));
        assertTrue(readiness.get("blockers").toString()
                .contains("CI_FAILED"));
    }

    @Test
    void unavailableCiDoesNotDiscardExistingAnalysis() {

        prepare(true, true);

        when(checkEvidenceService.collect("acme", "demo", HEAD))
                .thenReturn(Map.of(
                        "headSha", HEAD,
                        "status", "UNAVAILABLE",
                        "coverageComplete", false));

        var result = service.analyze("acme", "demo", 7);

        assertNotNull(result.get("changeRisk"));
        assertNotNull(result.get("testImpact"));
        assertNotNull(result.get("review"));

        var readiness = (Map<?, ?>) result.get("mergeReadiness");

        assertEquals("INSUFFICIENT_EVIDENCE",
                readiness.get("status"));
    }

    @Test
    void incompleteFileCoveragePreventsReadiness() {

        prepare(false, true);

        var result = service.analyze("acme", "demo", 7);

        var readiness = (Map<?, ?>) result.get("mergeReadiness");

        assertEquals("INSUFFICIENT_EVIDENCE",
                readiness.get("status"));

        assertTrue(readiness.get("evidenceGaps").toString()
                .contains("FILE_COVERAGE_INCOMPLETE"));
    }

    @Test
    void staleCiEvidencePreventsReadiness() {

        prepare(true, true);

        when(checkEvidenceService.collect("acme", "demo", HEAD))
                .thenReturn(Map.of(
                        "headSha", BASE,
                        "status", "PASSED",
                        "coverageComplete", true));

        var result = service.analyze("acme", "demo", 7);

        var readiness = (Map<?, ?>) result.get("mergeReadiness");

        assertEquals("INSUFFICIENT_EVIDENCE",
                readiness.get("status"));

        assertEquals(false, readiness.get("ciHeadVerified"));
    }

}
