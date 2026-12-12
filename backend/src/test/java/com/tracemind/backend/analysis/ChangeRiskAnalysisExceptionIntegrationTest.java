package com.tracemind.backend.analysis;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ChangeRiskAnalysisExceptionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChangeRiskAnalysisService changeRiskAnalysisService;

    @MockitoBean
    private CodeAnalysisService codeAnalysisService;

    @Test
    void returnsDescriptiveNotFoundResponseThroughMvcPipeline()
            throws Exception {

        when(changeRiskAnalysisService.analyze(
                "spring-projects",
                "spring-petclinic",
                "invalid-reference",
                "valid-reference"))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Repository or comparison reference not found, or not publicly accessible."
                ));

        mockMvc.perform(get(
                        "/api/v1/change-risk/spring-projects/spring-petclinic")
                        .param("base", "invalid-reference")
                        .param("head", "valid-reference"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value(
                        "Repository or comparison reference not found, or not publicly accessible."
                ));
    }

    @Test
    void returnsDescriptiveRateLimitResponseThroughMvcPipeline()
            throws Exception {

        when(changeRiskAnalysisService.analyze(
                "spring-projects",
                "spring-petclinic",
                "base-reference",
                "head-reference"))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub API rate limit or access restriction reached."
                ));

        mockMvc.perform(get(
                        "/api/v1/change-risk/spring-projects/spring-petclinic")
                        .param("base", "base-reference")
                        .param("head", "head-reference"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").value(
                        "GitHub API rate limit or access restriction reached."
                ));
    }

    @Test
    void returnsDescriptiveRateLimitResponseFromCodeAnalysisEndpoint()
            throws Exception {

        when(codeAnalysisService.analyze("expressjs", "express"))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GitHub API rate limit or access restriction reached."
                ));

        mockMvc.perform(get("/api/v1/code-analysis/expressjs/express"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").value(
                        "GitHub API rate limit or access restriction reached."
                ));
    }
}
