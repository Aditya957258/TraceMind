package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CodeAnalysisControllerTest {

    private CodeAnalysisService codeAnalysisService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        codeAnalysisService = mock(CodeAnalysisService.class);

        mockMvc = MockMvcBuilders
                .standaloneSetup(new CodeAnalysisController(codeAnalysisService))
                .build();

        when(codeAnalysisService.analyze("acme", "demo"))
                .thenReturn(Map.of("findingCount", 0));
    }

    @Test
    void analyzesCodeUsingOwnerAndRepoPathParameters()
            throws Exception {

        mockMvc.perform(get("/api/v1/code-analysis/acme/demo"))
                .andExpect(status().isOk());

        verify(codeAnalysisService).analyze("acme", "demo");
    }
}
