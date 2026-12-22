package com.tracemind.backend.project;

import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.security.Principal;

import com.tracemind.backend.analysis.GitHubAnalysisService;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataIntegrityViolationException;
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
    "http://127.0.0.1:5175",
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
    public List<Project> getAllProjects(Principal principal) {
        return projectRepository.findAllByOwnerId(ownerId(principal));
    }

    // Verify GitHub repository accessibility on demand
    @GetMapping("/{id}/connection-status")
    public ConnectionStatusResponse getConnectionStatus(
            @PathVariable Long id, Principal principal) {

        Project project = projectRepository.findByIdAndOwnerId(id, ownerId(principal))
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
            @Valid @RequestBody CreateProjectRequest request,
            Principal principal) {

        UUID owner = ownerId(principal);

        String repositoryUrl = request.repositoryUrl()
                .trim()
                .replaceAll("/+$", "")
                .replaceFirst("(?i)\\.git$", "");

        String repositoryName = repositoryUrl.substring(
                repositoryUrl.lastIndexOf('/') + 1);

        if (repositoryUrl.length() > 255
                || repositoryName.isBlank()
                || repositoryName.equals(".")
                || repositoryName.equals("..")
                || repositoryUrl.substring(
                    "https://github.com/".length()
                ).split("/", -1).length != 2) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid GitHub repository URL");
        }

        List<String> equivalentRepositoryUrls = List.of(
                repositoryUrl,
                repositoryUrl + "/",
                repositoryUrl + ".git",
                repositoryUrl + ".git/"
        );

        if (projectRepository.existsByOwnerIdAndRepositoryUrlIgnoreCaseIn(owner,
                equivalentRepositoryUrls)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A project with this GitHub repository already exists"
            );
        }

        Project project = new Project(
                owner,
                request.name().trim(),
                request.description() == null
                        ? null
                        : request.description().trim(),
                repositoryUrl
        );

        try {
            return projectRepository.save(project);
        } catch (DataIntegrityViolationException failure) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Project creation conflicts with existing data",
                    failure);
        }
    }

    // Delete a project by ID
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProject(@PathVariable Long id, Principal principal) {

        if (projectRepository.deleteByIdAndOwnerId(
                id, ownerId(principal)) == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Project not found"
            );
        }


    }

    private static UUID ownerId(Principal principal) {

        if (principal == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        try {
            return UUID.fromString(principal.getName());
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid authenticated identity");
        }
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