package com.tracemind.backend.workspace;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects")
public class WorkspaceProjectController {

    private final WorkspaceProjectService projects;

    public WorkspaceProjectController(
            WorkspaceProjectService projects) {
        this.projects = projects;
    }

    public record ProjectRequest(
            String name,
            String description,
            String repositoryUrl) {}

    public record ProjectPage(
            List<WorkspaceProjectSummary> content,
            int page,
            int size,
            long totalElements,
            int totalPages,
            boolean hasNext) {}

    @GetMapping
    public ResponseEntity<ProjectPage> list(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        var result = projects.list(
                actor(principal), workspaceId, page, size);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ProjectPage(
                        result.getContent(),
                        result.getNumber(),
                        result.getSize(),
                        result.getTotalElements(),
                        result.getTotalPages(),
                        result.hasNext()));
    }

    @GetMapping("/{projectId}")
    public ResponseEntity<WorkspaceProjectSummary> get(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(projects.get(
                        actor(principal),
                        workspaceId,
                        projectId));
    }

    @PostMapping
    public ResponseEntity<WorkspaceProjectSummary> create(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestBody ProjectRequest request) {

        if (request == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Repository details are required");
        }

        var result = projects.create(
                actor(principal),
                workspaceId,
                request.name(),
                request.description(),
                request.repositoryUrl());

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(result);
    }

    @DeleteMapping("/{projectId}")
    public ResponseEntity<Void> delete(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId) {

        projects.delete(
                actor(principal),
                workspaceId,
                projectId);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private static String actor(Principal principal) {

        if (principal == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED);
        }

        return principal.getName();
    }
}
