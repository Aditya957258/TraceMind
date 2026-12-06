package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DependencyAnalysisControllerTest {

    private DependencyAnalysisService dependencyAnalysisService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        dependencyAnalysisService = mock(DependencyAnalysisService.class);

        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new DependencyAnalysisController(dependencyAnalysisService))
                .build();

        when(dependencyAnalysisService.analyze(anyString(), anyString(), nullable(String.class)))
                .thenReturn(Map.of("status", "AVAILABLE"));
    }

    @Test
    void analyzesDependenciesUsingDefaultBranchWhenRefIsOmitted()
            throws Exception {

        mockMvc.perform(get("/api/v1/dependencies/acme/demo"))
                .andExpect(status().isOk());

        verify(dependencyAnalysisService)
                .analyze("acme", "demo", null);
    }

    @Test
    void analyzesDependenciesUsingRequestedRef()
            throws Exception {

        mockMvc.perform(get("/api/v1/dependencies/acme/demo")
                        .param("ref", "feature/my-change"))
                .andExpect(status().isOk());

        verify(dependencyAnalysisService)
                .analyze("acme", "demo", "feature/my-change");
    }
}
