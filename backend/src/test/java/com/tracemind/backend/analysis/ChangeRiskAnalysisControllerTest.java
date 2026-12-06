package com.tracemind.backend.analysis;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChangeRiskAnalysisControllerTest {

    private ChangeRiskAnalysisService changeRiskAnalysisService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        changeRiskAnalysisService = mock(ChangeRiskAnalysisService.class);

        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new ChangeRiskAnalysisController(changeRiskAnalysisService))
                .build();

        when(changeRiskAnalysisService.analyze("acme", "demo", "main", "feature"))
                .thenReturn(Map.of("riskLevel", "LOW"));
    }

    @Test
    void analyzesChangeUsingPathAndQueryParameters()
            throws Exception {

        mockMvc.perform(get("/api/v1/change-risk/acme/demo")
                        .param("base", "main")
                        .param("head", "feature"))
                .andExpect(status().isOk());

        verify(changeRiskAnalysisService)
                .analyze("acme", "demo", "main", "feature");
    }

    @Test
    void rejectsRequestWhenRequiredQueryParameterIsMissing()
            throws Exception {

        mockMvc.perform(get("/api/v1/change-risk/acme/demo")
                        .param("base", "main"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(changeRiskAnalysisService);
    }
}
