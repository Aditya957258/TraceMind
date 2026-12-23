package com.tracemind.backend.workspace;

import com.tracemind.backend.security.AccountAuthenticationService;
import com.tracemind.backend.security.UserAccount;

import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class WorkspaceCollaborationService {

    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final WorkspaceInvitationRepository invitations;
    private final AccountAuthenticationService accounts;
    private final EntityManager entityManager;
    private final WorkspaceEventService events;

    public WorkspaceCollaborationService(
            WorkspaceRepository workspaces,
            WorkspaceMemberRepository members,
            WorkspaceInvitationRepository invitations,
            AccountAuthenticationService accounts,
            EntityManager entityManager,
            WorkspaceEventService events) {

        this.workspaces = workspaces;
        this.members = members;
        this.invitations = invitations;
        this.accounts = accounts;
        this.entityManager = entityManager;
        this.events = events;
    }

    public WorkspaceInvitationSummary invite(
            String principal,
            UUID workspaceId,
            String email,
            WorkspaceRole role) {

        UUID actor = activeUser(principal);
        Workspace workspace = lockForMember(workspaceId, actor);

        WorkspaceMember manager = membership(workspaceId, actor);

        requireManageRole(manager, role);

        UUID recipient = accounts.findActiveAccountId(email);

        if (actor.equals(recipient)
                || members.findByWorkspace_IdAndUser_Id(
                        workspaceId, recipient).isPresent()) {

            throw conflict("Account is already a workspace member");
        }

        Instant now = Instant.now();

        var existing = invitations
                .findAllByWorkspace_IdAndRecipient_IdAndStatus(
                        workspaceId,
                        recipient,
                        InvitationStatus.PENDING);

        for (var invitation : existing) {

            if (invitation.isPendingAt(now)) {
                throw conflict("An active invitation already exists");
            }

            invitation.respond(InvitationStatus.EXPIRED, now);
        }

        var invitation = invitations.saveAndFlush(
                new WorkspaceInvitation(
                        workspace,
                        user(recipient),
                        user(actor),
                        role));

        events.notifyUser(
                recipient, workspaceId, actor,
                WorkspaceEventType.INVITATION_RECEIVED,
                invitation.getId());

        return summary(invitation);
    }

    @Transactional(readOnly = true)
    public List<WorkspaceInvitationSummary> inbox(
            String principal) {

        UUID actor = activeUser(principal);
        Instant now = Instant.now();

        return invitations
                .findAllByRecipient_IdAndStatusOrderByCreatedAtDesc(
                        actor, InvitationStatus.PENDING)
                .stream()
                .filter(invitation -> invitation.isPendingAt(now))
                .map(this::summary)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<WorkspaceInvitationSummary> pendingInvitations(
            String principal,
            UUID workspaceId) {

        UUID actor = activeUser(principal);
        WorkspaceMember manager = membership(workspaceId, actor);

        if (!manager.getRole().canManageMembers()) {
            throw forbidden();
        }

        Instant now = Instant.now();

        return invitations
                .findAllByWorkspace_IdAndStatusOrderByCreatedAtDesc(
                        workspaceId, InvitationStatus.PENDING)
                .stream()
                .filter(invitation -> invitation.isPendingAt(now))
                .map(this::summary)
                .toList();
    }

    public WorkspaceInvitationSummary accept(
            String principal,
            UUID invitationId) {

        UUID actor = activeUser(principal);

        WorkspaceInvitation invitation =
                recipientInvitation(invitationId, actor);

        UUID workspaceId = invitation.getWorkspaceId();

        Workspace workspace = lockWorkspace(workspaceId);

        entityManager.refresh(invitation);

        Instant now = Instant.now();

        requirePending(invitation, now);

        UUID inviterId = invitation.getInviterId();

        UserAccount inviter = entityManager.find(
                UserAccount.class, inviterId);

        var manager = members.findByWorkspace_IdAndUser_Id(
                workspaceId, inviterId);

        if (inviter == null
                || !inviter.isEnabled()
                || manager.isEmpty()
                || !manager.get().getRole().canManageRole(
                        invitation.getRole())) {

            throw conflict(
                    "Invitation is no longer authorized");
        }

        if (members.findByWorkspace_IdAndUser_Id(
                workspaceId, actor).isPresent()) {

            throw conflict("Account is already a workspace member");
        }

        members.saveAndFlush(new WorkspaceMember(
                workspace,
                user(actor),
                invitation.getRole()));

        invitation.respond(InvitationStatus.ACCEPTED, now);

        events.recordActivity(
                workspaceId, actor,
                WorkspaceEventType.INVITATION_ACCEPTED,
                actor);

        events.notifyUser(
                inviterId, workspaceId, actor,
                WorkspaceEventType.INVITATION_ACCEPTED,
                invitation.getId());

        return summary(invitation);
    }

    public WorkspaceInvitationSummary decline(
            String principal,
            UUID invitationId) {

        UUID actor = activeUser(principal);

        WorkspaceInvitation invitation =
                recipientInvitation(invitationId, actor);

        lockWorkspace(invitation.getWorkspaceId());

        entityManager.refresh(invitation);

        Instant now = Instant.now();

        requirePending(invitation, now);

        invitation.respond(InvitationStatus.DECLINED, now);

        events.notifyUser(
                invitation.getInviterId(),
                invitation.getWorkspaceId(),
                actor,
                WorkspaceEventType.INVITATION_DECLINED,
                invitation.getId());

        return summary(invitation);
    }

    public WorkspaceInvitationSummary revoke(
            String principal,
            UUID workspaceId,
            UUID invitationId) {

        UUID actor = activeUser(principal);

        lockForMember(workspaceId, actor);

        WorkspaceMember manager = membership(workspaceId, actor);

        if (!manager.getRole().canManageMembers()) {
            throw forbidden();
        }

        WorkspaceInvitation invitation = invitations
                .findByIdAndWorkspace_Id(invitationId, workspaceId)
                .orElseThrow(
                        WorkspaceCollaborationService::notFound);

        requireManageRole(manager, invitation.getRole());

        Instant now = Instant.now();

        requirePending(invitation, now);

        invitation.respond(InvitationStatus.REVOKED, now);

        events.notifyUser(
                invitation.getRecipientId(),
                workspaceId, actor,
                WorkspaceEventType.INVITATION_REVOKED,
                invitation.getId());

        return summary(invitation);
    }

    @Transactional(readOnly = true)
    public List<WorkspaceMemberSummary> listMembers(
            String principal,
            UUID workspaceId) {

        membership(workspaceId, activeUser(principal));

        return members
                .findAllByWorkspace_IdOrderByJoinedAtAsc(workspaceId)
                .stream()
                .map(this::memberSummary)
                .toList();
    }

    public WorkspaceMemberSummary changeRole(
            String principal,
            UUID workspaceId,
            UUID targetUserId,
            WorkspaceRole next) {

        UUID actor = activeUser(principal);

        lockForMember(workspaceId, actor);

        WorkspaceMember manager = membership(workspaceId, actor);

        if (!manager.getRole().canManageMembers()
                || actor.equals(targetUserId)) {
            throw forbidden();
        }

        WorkspaceMember target =
                membership(workspaceId, targetUserId);

        requireManageRole(manager, target.getRole());
        requireManageRole(manager, next);

        if (target.getRole() != next) {
            revokeIssuedInvitations(workspaceId, targetUserId);
            target.changeRole(next);

            events.recordActivity(
                    workspaceId, actor,
                    WorkspaceEventType.MEMBER_ROLE_CHANGED,
                    targetUserId);

            events.notifyUser(
                    targetUserId, workspaceId, actor,
                    WorkspaceEventType.MEMBER_ROLE_CHANGED,
                    targetUserId);
        }

        return memberSummary(target);
    }

    public void removeMember(
            String principal,
            UUID workspaceId,
            UUID targetUserId) {

        UUID actor = activeUser(principal);

        lockForMember(workspaceId, actor);

        WorkspaceMember manager = membership(workspaceId, actor);

        if (!manager.getRole().canManageMembers()
                || actor.equals(targetUserId)) {
            throw forbidden();
        }

        WorkspaceMember target =
                membership(workspaceId, targetUserId);

        requireManageRole(manager, target.getRole());

        revokeIssuedInvitations(workspaceId, targetUserId);

        members.delete(target);

        events.recordActivity(
                workspaceId, actor,
                WorkspaceEventType.MEMBER_REMOVED,
                targetUserId);

        events.notifyUser(
                targetUserId, workspaceId, actor,
                WorkspaceEventType.MEMBER_REMOVED,
                targetUserId);
    }

    private void revokeIssuedInvitations(
            UUID workspaceId,
            UUID inviterId) {

        Instant now = Instant.now();

        var pending = invitations
                .findAllByWorkspace_IdAndStatusOrderByCreatedAtDesc(
                        workspaceId, InvitationStatus.PENDING);

        for (var invitation : pending) {

            if (invitation.getInviterId().equals(inviterId)) {

                invitation.respond(
                        invitation.isPendingAt(now)
                            ? InvitationStatus.REVOKED
                            : InvitationStatus.EXPIRED,
                        now);
            }
        }
    }

    private UUID activeUser(String principal) {

        if (principal == null || principal.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        return accounts.currentUser(principal).id();
    }

    private Workspace lockWorkspace(UUID workspaceId) {

        if (workspaceId == null) {
            throw notFound();
        }

        return workspaces.findForUpdate(workspaceId)
                .orElseThrow(
                        WorkspaceCollaborationService::notFound);
    }

    private Workspace lockForMember(
            UUID workspaceId,
            UUID actor) {

        membership(workspaceId, actor);

        Workspace workspace = lockWorkspace(workspaceId);

        WorkspaceMember current = membership(workspaceId, actor);

        entityManager.refresh(current);

        return workspace;
    }

    private WorkspaceMember membership(
            UUID workspaceId,
            UUID userId) {

        if (workspaceId == null || userId == null) {
            throw notFound();
        }

        return members.findByWorkspace_IdAndUser_Id(
                workspaceId, userId)
                .orElseThrow(
                        WorkspaceCollaborationService::notFound);
    }

    private WorkspaceInvitation recipientInvitation(
            UUID invitationId,
            UUID recipientId) {

        if (invitationId == null) {
            throw notFound();
        }

        return invitations.findByIdAndRecipient_Id(
                invitationId, recipientId)
                .orElseThrow(
                        WorkspaceCollaborationService::notFound);
    }

    private static void requireManageRole(
            WorkspaceMember manager,
            WorkspaceRole role) {

        if (!manager.getRole().canManageRole(role)) {
            throw forbidden();
        }
    }

    private static void requirePending(
            WorkspaceInvitation invitation,
            Instant now) {

        if (!invitation.isPendingAt(now)) {
            throw conflict("Invitation is no longer active");
        }
    }

    private UserAccount user(UUID id) {

        return entityManager.getReference(
                UserAccount.class, id);
    }

    private WorkspaceInvitationSummary summary(
            WorkspaceInvitation invitation) {

        Workspace workspace = workspaces.findById(
                invitation.getWorkspaceId())
                .orElseThrow(
                        WorkspaceCollaborationService::notFound);

        return new WorkspaceInvitationSummary(
                invitation.getId(),
                workspace.getId(),
                workspace.getName(),
                invitation.getRecipientId(),
                invitation.getInviterId(),
                invitation.getRole(),
                invitation.getStatus(),
                invitation.getCreatedAt(),
                invitation.getExpiresAt());
    }

    private WorkspaceMemberSummary memberSummary(
            WorkspaceMember member) {

        UserAccount account = user(member.getUserId());

        return new WorkspaceMemberSummary(
                member.getUserId(),
                account.getDisplayName(),
                member.getRole(),
                member.getJoinedAt());
    }

    private static ResponseStatusException notFound() {

        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Workspace resource not found");
    }

    private static ResponseStatusException forbidden() {

        return new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Insufficient workspace permissions");
    }

    private static ResponseStatusException conflict(String message) {

        return new ResponseStatusException(
                HttpStatus.CONFLICT, message);
    }
}
