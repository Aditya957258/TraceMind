package com.tracemind.backend.workspace;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces")
public class WorkspaceController {

    private final WorkspaceService service;

    public WorkspaceController(WorkspaceService service) {
        this.service = service;
    }

    public record WorkspaceNameRequest(String name) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkspaceSummary create(
            Principal principal,
            @RequestBody WorkspaceNameRequest request) {

        return service.create(
                authenticatedPrincipal(principal),
                request.name());
    }

    @GetMapping
    public List<WorkspaceSummary> list(
            Principal principal) {

        return service.list(
                authenticatedPrincipal(principal));
    }

    @GetMapping("/{workspaceId}")
    public WorkspaceSummary get(
            Principal principal,
            @PathVariable UUID workspaceId) {

        return service.get(
                authenticatedPrincipal(principal),
                workspaceId);
    }

    @PostMapping("/{workspaceId}/rename")
    public WorkspaceSummary rename(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestBody WorkspaceNameRequest request) {

        return service.rename(
                authenticatedPrincipal(principal),
                workspaceId,
                request.name());
    }

    private static String authenticatedPrincipal(
            Principal principal) {

        if (principal == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        return principal.getName();
    }
}
