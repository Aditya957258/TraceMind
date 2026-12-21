package com.tracemind.backend.analysis;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

import com.tracemind.backend.GlobalExceptionHandler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RepositoryIntelligenceControllerTest {

    private final RepositoryIntelligenceOrchestrator orchestrator =
            mock(RepositoryIntelligenceOrchestrator.class);

    private MockMvc mvc;

    private static final String URL =
            "/api/v1/repository-intelligence/example/project";

    @BeforeEach
    void setup() {

        mvc = MockMvcBuilders.standaloneSetup(
                new RepositoryIntelligenceController(orchestrator))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void defaultsToDeterministicAnalysis() throws Exception {

        when(orchestrator.analyze(
                "example", "project", null, false))
                .thenReturn(Map.of(
                        "repository", "example/project",
                        "analysisMode", "DETERMINISTIC"
                ));

        mvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Cache-Control", "no-store"))
                .andExpect(jsonPath("$.analysisMode")
                        .value("DETERMINISTIC"));

        verify(orchestrator).analyze(
                "example", "project", null, false);
    }

    @Test
    void forwardsReferenceAndAiOption() throws Exception {

        when(orchestrator.analyze(
                "example", "project", "develop", true))
                .thenReturn(Map.of(
                        "analysisMode", "AI_ASSISTED"
                ));

        mvc.perform(get(URL)
                        .param("ref", "develop")
                        .param("includeAi", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisMode")
                        .value("AI_ASSISTED"));

        verify(orchestrator).analyze(
                "example", "project", "develop", true);
    }

    @Test
    void rejectsInvalidAiOption() throws Exception {

        mvc.perform(get(URL)
                        .param("includeAi", "invalid"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(orchestrator);
    }

    @Test
    void returnsDescriptiveNotFoundError() throws Exception {

        when(orchestrator.analyze(
                "example", "project", null, false))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository or reference not found."
                ));

        mvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message")
                        .value("Repository or reference not found."));
    }

    @Test
    void returnsRateLimitError() throws Exception {

        when(orchestrator.analyze(
                "example", "project", null, false))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub rate limit reached."
                ));

        mvc.perform(get(URL))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void rejectsConcurrentAnalysisAndReleasesPermit()
            throws Exception {

        var controller =
                new RepositoryIntelligenceController(orchestrator);

        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        when(orchestrator.analyze(
                "example", "project", null, false))
                .thenAnswer(invocation -> {
                    entered.countDown();

                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Test release timed out");
                    }

                    return Map.of("analysisMode", "DETERMINISTIC");
                });

        try (var executor = Executors.newSingleThreadExecutor()) {

            var first = executor.submit(() ->
                    controller.analyze(
                            "example", "project", null, false));

            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));

                var error = assertThrows(
                        ResponseStatusException.class,
                        () -> controller.analyze(
                                "example", "project", null, false));

                assertEquals(
                        HttpStatus.TOO_MANY_REQUESTS,
                        error.getStatusCode());

                assertEquals(
                        "Repository intelligence is busy. Please retry shortly.",
                        error.getReason());

                verify(orchestrator, times(1)).analyze(
                        "example", "project", null, false);

            } finally {
                release.countDown();
            }

            assertEquals(HttpStatus.OK,
                    first.get(5, TimeUnit.SECONDS).getStatusCode());

            assertEquals(HttpStatus.OK,
                    controller.analyze(
                            "example", "project", null, false)
                            .getStatusCode());

            verify(orchestrator, times(2)).analyze(
                    "example", "project", null, false);
        }
    }

    @Test
    void releasesPermitAfterAnalysisFailure() throws Exception {

        when(orchestrator.analyze(
                "example", "project", null, false))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "GitHub retrieval failed."))
                .thenReturn(Map.of(
                        "analysisMode", "DETERMINISTIC"));

        mvc.perform(get(URL))
                .andExpect(status().isBadGateway());

        mvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisMode")
                        .value("DETERMINISTIC"));

        verify(orchestrator, times(2)).analyze(
                "example", "project", null, false);
    }
}
