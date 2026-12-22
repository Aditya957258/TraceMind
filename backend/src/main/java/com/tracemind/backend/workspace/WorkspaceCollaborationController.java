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
@RequestMapping("/api/v1")
public class WorkspaceCollaborationController {

    private final WorkspaceCollaborationService service;

    public WorkspaceCollaborationController(
            WorkspaceCollaborationService service) {

        this.service = service;
    }

    public record InvitationRequest(
            String email,
            WorkspaceRole role) {
    }

    public record RoleRequest(WorkspaceRole role) {
    }

    @PostMapping("/workspaces/{workspaceId}/invitations")
    public ResponseEntity<WorkspaceInvitationSummary> invite(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestBody InvitationRequest request) {

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(service.invite(
                        actor(principal),
                        workspaceId,
                        request.email(),
                        request.role()));
    }

    @GetMapping("/workspace-invitations")
    public ResponseEntity<List<WorkspaceInvitationSummary>> inbox(
            Principal principal) {

        return response(service.inbox(actor(principal)));
    }

    @GetMapping("/workspaces/{workspaceId}/invitations")
    public ResponseEntity<List<WorkspaceInvitationSummary>> pending(
            Principal principal,
            @PathVariable UUID workspaceId) {

        return response(service.pendingInvitations(
                actor(principal), workspaceId));
    }

    @PostMapping("/workspace-invitations/{invitationId}/accept")
    public ResponseEntity<WorkspaceInvitationSummary> accept(
            Principal principal,
            @PathVariable UUID invitationId) {

        return response(service.accept(
                actor(principal), invitationId));
    }

    @PostMapping("/workspace-invitations/{invitationId}/decline")
    public ResponseEntity<WorkspaceInvitationSummary> decline(
            Principal principal,
            @PathVariable UUID invitationId) {

        return response(service.decline(
                actor(principal), invitationId));
    }

    @PostMapping(
        "/workspaces/{workspaceId}/invitations/{invitationId}/revoke"
    )
    public ResponseEntity<WorkspaceInvitationSummary> revoke(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID invitationId) {

        return response(service.revoke(
                actor(principal), workspaceId, invitationId));
    }

    @GetMapping("/workspaces/{workspaceId}/members")
    public ResponseEntity<List<WorkspaceMemberSummary>> members(
            Principal principal,
            @PathVariable UUID workspaceId) {

        return response(service.listMembers(
                actor(principal), workspaceId));
    }

    @PostMapping(
        "/workspaces/{workspaceId}/members/{userId}/role"
    )
    public ResponseEntity<WorkspaceMemberSummary> changeRole(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId,
            @RequestBody RoleRequest request) {

        return response(service.changeRole(
                actor(principal),
                workspaceId,
                userId,
                request.role()));
    }

    @DeleteMapping(
        "/workspaces/{workspaceId}/members/{userId}"
    )
    public ResponseEntity<Void> removeMember(
            Principal principal,
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId) {

        service.removeMember(
                actor(principal), workspaceId, userId);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private static <T> ResponseEntity<T> response(T body) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(body);
    }

    private static String actor(Principal principal) {

        if (principal == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        return principal.getName();
    }
}
