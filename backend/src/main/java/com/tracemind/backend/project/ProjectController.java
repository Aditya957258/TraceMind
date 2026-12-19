package com.tracemind.backend.project;

import java.net.URI;
import java.util.List;

import com.tracemind.backend.analysis.GitHubAnalysisService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/projects")
@CrossOrigin(origins = {
    "http://localhost:5173",
    "http://localhost:5174",
    "http://127.0.0.1:5174",
    "https://tracemind-frontend.onrender.com"
})
public class ProjectController {

    private final ProjectRepository projectRepository;
    private final GitHubAnalysisService githubAnalysisService;

    public ProjectController(
            ProjectRepository projectRepository,
            GitHubAnalysisService githubAnalysisService) {
        this.projectRepository = projectRepository;
        this.githubAnalysisService = githubAnalysisService;
    }

    // Get all projects
    @GetMapping
    public List<Project> getAllProjects() {
        return projectRepository.findAll();
    }

    // Verify GitHub repository accessibility on demand
    @GetMapping("/{id}/connection-status")
    public ConnectionStatusResponse getConnectionStatus(
            @PathVariable Long id) {

        Project project = projectRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Project not found"
                ));

        try {
            String repositoryUrl = project.getRepositoryUrl();

            if (repositoryUrl == null || repositoryUrl.isBlank()) {
                return new ConnectionStatusResponse("UNKNOWN");
            }

            URI uri = URI.create(repositoryUrl);

            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !"github.com".equalsIgnoreCase(uri.getHost())
                    || uri.getPort() != -1
                    || uri.getUserInfo() != null
                    || uri.getQuery() != null
                    || uri.getFragment() != null) {
                return new ConnectionStatusResponse("UNKNOWN");
            }

            String path = uri.getRawPath().replaceAll("^/+|/+$", "");
            String[] segments = path.split("/");

            if (segments.length != 2
                    || !segments[0].matches("[A-Za-z0-9-]+")
                    || !segments[1].matches("[A-Za-z0-9_.-]+")) {
                return new ConnectionStatusResponse("UNKNOWN");
            }

            String owner = segments[0];
            String repo = segments[1].replaceFirst("(?i)\\.git$", "");

            if (repo.isBlank()
                    || repo.equals(".")
                    || repo.equals("..")) {
                return new ConnectionStatusResponse("UNKNOWN");
            }

            return new ConnectionStatusResponse(
                    githubAnalysisService.verifyRepository(owner, repo)
            );

        } catch (IllegalArgumentException ex) {
            return new ConnectionStatusResponse("UNKNOWN");
        }
    }

    public record ConnectionStatusResponse(String status) {}

    // Create a new project
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Project createProject(
            @Valid @RequestBody CreateProjectRequest request) {

        String repositoryUrl = request.repositoryUrl()
                .trim()
                .replaceAll("/+$", "")
                .replaceFirst("(?i)\\.git$", "");

        List<String> equivalentRepositoryUrls = List.of(
                repositoryUrl,
                repositoryUrl + "/",
                repositoryUrl + ".git",
                repositoryUrl + ".git/"
        );

        if (projectRepository.existsByRepositoryUrlIgnoreCaseIn(
                equivalentRepositoryUrls)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A project with this GitHub repository already exists"
            );
        }

        Project project = new Project(
                request.name().trim(),
                request.description() == null
                        ? null
                        : request.description().trim(),
                repositoryUrl
        );

        return projectRepository.save(project);
    }

    // Delete a project by ID
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProject(@PathVariable Long id) {

        if (!projectRepository.existsById(id)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Project not found"
            );
        }

        projectRepository.deleteById(id);
    }

    // Request validation
    public record CreateProjectRequest(

            @NotBlank(message = "Project name is required")
            @Size(max = 255, message = "Project name cannot exceed 255 characters")
            String name,

            @Size(max = 2000, message = "Description cannot exceed 2000 characters")
            String description,

            @NotBlank(message = "Repository URL is required")
            @Size(max = 2048, message = "Repository URL cannot exceed 2048 characters")
            @Pattern(
                    regexp = "^https://github\\.com/[A-Za-z0-9-]+/[A-Za-z0-9_.-]+/?$",
                    message = "Enter a valid HTTPS GitHub repository URL"
            )
            String repositoryUrl

    ) {}
}