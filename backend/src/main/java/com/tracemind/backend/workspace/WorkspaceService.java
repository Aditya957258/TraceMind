package com.tracemind.backend.workspace;

import com.tracemind.backend.security.AccountAuthenticationService;
import com.tracemind.backend.security.UserAccount;

import jakarta.persistence.EntityManager;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceService {

    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final AccountAuthenticationService accounts;
    private final EntityManager entityManager;
    private final WorkspaceEventService events;

    public WorkspaceService(
            WorkspaceRepository workspaces,
            WorkspaceMemberRepository members,
            AccountAuthenticationService accounts,
            EntityManager entityManager,
            WorkspaceEventService events) {

        this.workspaces = workspaces;
        this.members = members;
        this.accounts = accounts;
        this.entityManager = entityManager;
        this.events = events;
    }

    @Transactional
    public WorkspaceSummary create(
            String principal,
            String name) {

        UUID userId = activeUser(principal);

        Workspace workspace = workspaces.save(
                new Workspace(validName(name)));

        UserAccount user = entityManager.getReference(
                UserAccount.class, userId);

        members.saveAndFlush(new WorkspaceMember(
                workspace,
                user,
                WorkspaceRole.OWNER));

        events.recordActivity(
                workspace.getId(),
                userId,
                WorkspaceEventType.WORKSPACE_CREATED,
                workspace.getId());

        return summary(workspace, WorkspaceRole.OWNER);
    }

    @Transactional(readOnly = true)
    public List<WorkspaceSummary> list(String principal) {

        UUID userId = activeUser(principal);

        return members
                .findAllByUser_IdOrderByJoinedAtAsc(userId)
                .stream()
                .map(member -> summary(
                        findWorkspace(member.getWorkspaceId()),
                        member.getRole()))
                .toList();
    }

    @Transactional(readOnly = true)
    public WorkspaceSummary get(
            String principal,
            UUID workspaceId) {

        WorkspaceMember member = requireMembership(
                activeUser(principal), workspaceId);

        return summary(
                findWorkspace(workspaceId),
                member.getRole());
    }

    @Transactional(readOnly = true)
    public WorkspaceRole requirePermission(
            String principal,
            UUID workspaceId,
            WorkspacePermission permission) {

        WorkspaceMember member = requireMembership(
                activeUser(principal), workspaceId);

        if (permission == null
                || !permission.allows(member.getRole())) {

            throw forbidden();
        }

        return member.getRole();
    }


    @Transactional(
        propagation = org.springframework.transaction.annotation
                .Propagation.MANDATORY
    )
    public WorkspaceRole requireLockedPermission(
            String principal,
            UUID workspaceId,
            WorkspacePermission permission) {

        UUID userId = activeUser(principal);

        requireMembership(userId, workspaceId);

        workspaces.findForUpdate(workspaceId)
                .orElseThrow(WorkspaceService::notFound);

        WorkspaceMember member =
                requireMembership(userId, workspaceId);

        entityManager.refresh(member);

        if (permission == null
                || !permission.allows(member.getRole())) {
            throw forbidden();
        }

        return member.getRole();
    }

    @Transactional
    public WorkspaceSummary rename(
            String principal,
            UUID workspaceId,
            String name) {

        UUID userId = activeUser(principal);

        requireMembership(userId, workspaceId);

        Workspace workspace = workspaces
                .findForUpdate(workspaceId)
                .orElseThrow(WorkspaceService::notFound);

        WorkspaceMember member =
                requireMembership(userId, workspaceId);

        entityManager.refresh(member);

        if (!member.getRole().canManageMembers()) {
            throw forbidden();
        }

        String nextName = validName(name);

        if (!workspace.getName().equals(nextName)) {
            workspace.rename(nextName);

            events.recordActivity(
                    workspaceId,
                    userId,
                    WorkspaceEventType.WORKSPACE_RENAMED,
                    workspaceId);
        }

        return summary(workspace, member.getRole());
    }

    private UUID activeUser(String principal) {

        if (principal == null || principal.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        return accounts.currentUser(principal).id();
    }

    private WorkspaceMember requireMembership(
            UUID userId,
            UUID workspaceId) {

        if (workspaceId == null) {
            throw notFound();
        }

        return members
                .findByWorkspace_IdAndUser_Id(
                        workspaceId, userId)
                .orElseThrow(WorkspaceService::notFound);
    }

    private Workspace findWorkspace(UUID workspaceId) {

        return workspaces.findById(workspaceId)
                .orElseThrow(WorkspaceService::notFound);
    }

    private static WorkspaceSummary summary(
            Workspace workspace,
            WorkspaceRole role) {

        return new WorkspaceSummary(
                workspace.getId(),
                workspace.getName(),
                role,
                workspace.getCreatedAt());
    }

    private static String validName(String name) {

        if (name == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Workspace name is required");
        }

        try {
            return Workspace.validateName(name);
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid workspace name",
                    failure);
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Workspace not found");
    }

    private static ResponseStatusException forbidden() {
        return new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Insufficient workspace permissions");
    }
}
