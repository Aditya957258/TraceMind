package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GitHubAnalysisControllerTest {

    private GitHubAnalysisService analysisService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        analysisService = mock(GitHubAnalysisService.class);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new GitHubAnalysisController(analysisService))
                .build();

        when(analysisService.analyzeRepository("acme", "demo"))
                .thenReturn(Map.of("name", "demo"));
    }

    @Test
    void analyzesRepositoryUsingOwnerAndRepoPathParameters()
            throws Exception {

        mockMvc.perform(get("/api/v1/analysis/acme/demo"))
                .andExpect(status().isOk());

        verify(analysisService).analyzeRepository("acme", "demo");
    }
}
