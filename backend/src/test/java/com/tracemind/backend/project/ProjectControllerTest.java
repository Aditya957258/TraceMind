package com.tracemind.backend.project;

import java.util.List;
import java.util.Optional;

import com.tracemind.backend.analysis.GitHubAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectControllerTest {

    private ProjectRepository projectRepository;
    private GitHubAnalysisService githubAnalysisService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        projectRepository = mock(ProjectRepository.class);
        githubAnalysisService = mock(GitHubAnalysisService.class);

        LocalValidatorFactoryBean validator =
                new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders
                .standaloneSetup(new ProjectController(projectRepository, githubAnalysisService))
                .setValidator(validator)
                .build();
    }

    @Test
    void getAllProjectsReturnsRepositoryProjects() throws Exception {
        Project project = new Project(
                "TraceMind",
                "Repository analysis platform",
                "https://github.com/Aditya957258/TraceMind"
        );

        when(projectRepository.findAll()).thenReturn(List.of(project));

        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("TraceMind"))
                .andExpect(jsonPath("$[0].description")
                        .value("Repository analysis platform"))
                .andExpect(jsonPath("$[0].repositoryUrl")
                        .value("https://github.com/Aditya957258/TraceMind"));
    }

    @Test
    void createProjectTrimsFieldsAndReturnsCreated() throws Exception {
        when(projectRepository.save(any(Project.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "  TraceMind  ",
                                  "description": "  Analyze repositories  ",
                                  "repositoryUrl": "https://github.com/Aditya957258/TraceMind"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("TraceMind"))
                .andExpect(jsonPath("$.description")
                        .value("Analyze repositories"))
                .andExpect(jsonPath("$.repositoryUrl")
                        .value("https://github.com/Aditya957258/TraceMind"));
    }

    @Test
    void createProjectAllowsNullDescription() throws Exception {
        when(projectRepository.save(any(Project.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "TraceMind",
                                  "description": null,
                                  "repositoryUrl": "https://github.com/Aditya957258/TraceMind"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").doesNotExist());
    }

    @Test
    void createProjectRejectsDuplicateRepositoryUrl() throws Exception {
        when(projectRepository.existsByRepositoryUrlIgnoreCaseIn(any()))
                .thenReturn(true);

        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Stylentra Copy",
                                  "description": "Duplicate repository",
                                  "repositoryUrl": "https://github.com/Aditya957258/Stylentra-E-Commerce-Website/"
                                }
                                """))
                .andExpect(status().isConflict());

        verify(projectRepository).existsByRepositoryUrlIgnoreCaseIn(
                eq(List.of(
                        "https://github.com/Aditya957258/Stylentra-E-Commerce-Website",
                        "https://github.com/Aditya957258/Stylentra-E-Commerce-Website/",
                        "https://github.com/Aditya957258/Stylentra-E-Commerce-Website.git",
                        "https://github.com/Aditya957258/Stylentra-E-Commerce-Website.git/"
                ))
        );
        verify(projectRepository, never()).save(any(Project.class));
    }

    @Test
    void createProjectRejectsDuplicateRepositoryUrlWithGitSuffix()
            throws Exception {
        when(projectRepository.existsByRepositoryUrlIgnoreCaseIn(
                eq(List.of(
                        "https://github.com/Aditya957258/TraceMind",
                        "https://github.com/Aditya957258/TraceMind/",
                        "https://github.com/Aditya957258/TraceMind.git",
                        "https://github.com/Aditya957258/TraceMind.git/"
                ))
        )).thenReturn(true);

        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "TraceMind Copy",
                                  "description": "Duplicate repository with git suffix",
                                  "repositoryUrl": "https://github.com/Aditya957258/TraceMind.git"
                                }
                                """))
                .andExpect(status().isConflict());

        verify(projectRepository, never()).save(any(Project.class));
    }

    @Test
    void createProjectRejectsBlankName() throws Exception {
        assertInvalidProject("""
                {
                  "name": "   ",
                  "description": "Description",
                  "repositoryUrl": "https://github.com/Aditya957258/TraceMind"
                }
                """);
    }

    @Test
    void createProjectRejectsMissingRepositoryUrl() throws Exception {
        assertInvalidProject("""
                {
                  "name": "TraceMind",
                  "description": "Description"
                }
                """);
    }

    @Test
    void createProjectRejectsInvalidRepositoryUrl() throws Exception {
        assertInvalidProject("""
                {
                  "name": "TraceMind",
                  "description": "Description",
                  "repositoryUrl": "http://github.com/Aditya957258/TraceMind"
                }
                """);
    }

    @Test
    void createProjectRejectsNameLongerThan255Characters()
            throws Exception {
        String longName = "a".repeat(256);

        assertInvalidProject("""
                {
                  "name": "%s",
                  "description": null,
                  "repositoryUrl": "https://github.com/Aditya957258/TraceMind"
                }
                """.formatted(longName));
    }

    @Test
    void createProjectRejectsDescriptionLongerThan2000Characters()
            throws Exception {
        String longDescription = "a".repeat(2001);

        assertInvalidProject("""
                {
                  "name": "TraceMind",
                  "description": "%s",
                  "repositoryUrl": "https://github.com/Aditya957258/TraceMind"
                }
                """.formatted(longDescription));
    }

    @Test
    void getConnectionStatusReturnsAccessibleForReachableRepository()
            throws Exception {
        Project project = new Project(
                "TraceMind",
                "Repository analysis platform",
                "https://github.com/Aditya957258/TraceMind"
        );

        when(projectRepository.findById(1L))
                .thenReturn(Optional.of(project));
        when(githubAnalysisService.verifyRepository(
                "Aditya957258", "TraceMind"))
                .thenReturn("ACCESSIBLE");

        mockMvc.perform(get("/api/v1/projects/1/connection-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCESSIBLE"));

        verify(githubAnalysisService).verifyRepository(
                "Aditya957258", "TraceMind");
    }

    @Test
    void getConnectionStatusReturnsUnavailableForMissingGitHubRepository()
            throws Exception {
        Project project = new Project(
                "TraceMind",
                null,
                "https://github.com/Aditya957258/TraceMind"
        );

        when(projectRepository.findById(1L))
                .thenReturn(Optional.of(project));
        when(githubAnalysisService.verifyRepository(
                "Aditya957258", "TraceMind"))
                .thenReturn("UNAVAILABLE");

        mockMvc.perform(get("/api/v1/projects/1/connection-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"));
    }

    @Test
    void getConnectionStatusReturnsUnknownForNullRepositoryUrl()
            throws Exception {
        Project project = new Project(
                "TraceMind",
                null,
                null
        );

        when(projectRepository.findById(4L))
                .thenReturn(Optional.of(project));

        mockMvc.perform(get("/api/v1/projects/4/connection-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNKNOWN"));

        verify(githubAnalysisService, never())
                .verifyRepository(any(), any());
    }

    @Test
    void getConnectionStatusReturnsUnknownForMalformedSavedUrl()
            throws Exception {
        Project project = new Project(
                "TraceMind",
                null,
                "not-a-valid-github-url"
        );

        when(projectRepository.findById(1L))
                .thenReturn(Optional.of(project));

        mockMvc.perform(get("/api/v1/projects/1/connection-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNKNOWN"));

        verify(githubAnalysisService, never())
                .verifyRepository(any(), any());
    }

    @Test
    void getConnectionStatusAcceptsGitRepositorySuffix()
            throws Exception {
        Project project = new Project(
                "TraceMind",
                null,
                "https://github.com/Aditya957258/TraceMind.git"
        );

        when(projectRepository.findById(2L))
                .thenReturn(Optional.of(project));
        when(githubAnalysisService.verifyRepository(
                "Aditya957258", "TraceMind"))
                .thenReturn("ACCESSIBLE");

        mockMvc.perform(get("/api/v1/projects/2/connection-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCESSIBLE"));

        verify(githubAnalysisService).verifyRepository(
                "Aditya957258", "TraceMind");
    }

    @Test
    void getConnectionStatusRejectsUnexpectedHostAndExtraPath()
            throws Exception {
        List<String> invalidUrls = List.of(
                "https://example.com/Aditya957258/TraceMind",
                "https://github.com/Aditya957258/TraceMind/tree/main",
                "https://github.com:8443/Aditya957258/TraceMind",
                "https://user@github.com/Aditya957258/TraceMind",
                "https://github.com/Aditya957258/TraceMind?tab=readme",
                "https://github.com/Aditya957258/TraceMind#readme",
                "https://github.com/Aditya957258/.",
                "https://github.com/Aditya957258/..",
                "https://github.com/Aditya957258/TraceMind%2Ftree"
        );

        for (int index = 0; index < invalidUrls.size(); index++) {
            Project project = new Project(
                    "Invalid Repository",
                    null,
                    invalidUrls.get(index)
            );

            when(projectRepository.findById((long) index + 10))
                    .thenReturn(Optional.of(project));

            mockMvc.perform(get(
                            "/api/v1/projects/{id}/connection-status",
                            index + 10))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UNKNOWN"));
        }

        verify(githubAnalysisService, never())
                .verifyRepository(any(), any());
    }

    @Test
    void getConnectionStatusPreservesUnknownGitHubResult()
            throws Exception {
        Project project = new Project(
                "TraceMind",
                null,
                "https://github.com/Aditya957258/TraceMind"
        );

        when(projectRepository.findById(3L))
                .thenReturn(Optional.of(project));
        when(githubAnalysisService.verifyRepository(
                "Aditya957258", "TraceMind"))
                .thenReturn("UNKNOWN");

        mockMvc.perform(get("/api/v1/projects/3/connection-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNKNOWN"));

        verify(githubAnalysisService).verifyRepository(
                "Aditya957258", "TraceMind");
    }

    @Test
    void getConnectionStatusReturnsNotFoundForMissingProject()
            throws Exception {
        when(projectRepository.findById(999L))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/projects/999/connection-status"))
                .andExpect(status().isNotFound());

        verify(githubAnalysisService, never())
                .verifyRepository(any(), any());
    }

    @Test
    void deleteProjectDeletesExistingProject() throws Exception {
        when(projectRepository.existsById(1L)).thenReturn(true);

        mockMvc.perform(delete("/api/v1/projects/1"))
                .andExpect(status().isNoContent());

        verify(projectRepository).deleteById(1L);
    }

    @Test
    void deleteProjectReturnsNotFoundForMissingProject()
            throws Exception {
        when(projectRepository.existsById(999L)).thenReturn(false);

        mockMvc.perform(delete("/api/v1/projects/999"))
                .andExpect(status().isNotFound());

        verify(projectRepository, never()).deleteById(999L);
    }

    private void assertInvalidProject(String requestBody)
            throws Exception {
        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isBadRequest());

        verify(projectRepository, never()).save(any(Project.class));
    }
}
