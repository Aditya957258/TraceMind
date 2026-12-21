package com.tracemind.backend.analysis;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PullRequestConcurrencyTest {

    @Test
    void rejectsConcurrentAnalysisAndReleasesPermit()
            throws Exception {

        var evidence = mock(PullRequestEvidenceService.class);

        var service = new PullRequestIntelligenceService(
                evidence,
                mock(ChangeRiskAnalysisService.class),
                mock(RepositorySnapshotFactory.class),
                mock(PullRequestReviewService.class),
                mock(PullRequestCheckEvidenceService.class),
                mock(MergeReadinessService.class));

        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        when(evidence.collect("owner", "repository", 42))
                .thenAnswer(invocation -> {
                    entered.countDown();

                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test timeout");
                    }

                    throw new IllegalStateException(
                            "Simulated analysis failure");
                });

        try (var executor = Executors.newSingleThreadExecutor()) {

            var first = executor.submit(() ->
                    assertThrows(IllegalStateException.class,
                            () -> service.analyze(
                                    "owner", "repository", 42, false)));

            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));

                var controller =
                        new PullRequestIntelligenceController(service);

                var error = assertThrows(
                        ResponseStatusException.class,
                        () -> controller.analyze(
                                "owner", "repository", 43, false));

                assertEquals(429, error.getStatusCode().value());

                verify(evidence, never()).collect(
                        "owner", "repository", 43);

            } finally {
                release.countDown();
            }

            first.get(5, TimeUnit.SECONDS);

            when(evidence.collect("owner", "repository", 43))
                    .thenThrow(new IllegalArgumentException(
                            "Next analysis entered"));

            assertThrows(IllegalArgumentException.class,
                    () -> service.analyze(
                            "owner", "repository", 43, false));

            verify(evidence).collect(
                    "owner", "repository", 43);
        }
    }
}
