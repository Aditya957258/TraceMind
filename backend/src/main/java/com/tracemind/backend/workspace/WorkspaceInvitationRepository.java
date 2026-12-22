package com.tracemind.backend.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface WorkspaceInvitationRepository
        extends JpaRepository<WorkspaceInvitation, UUID> {

    List<WorkspaceInvitation>
        findAllByRecipient_IdAndStatusOrderByCreatedAtDesc(
            UUID recipientId,
            InvitationStatus status);

    List<WorkspaceInvitation>
        findAllByWorkspace_IdAndStatusOrderByCreatedAtDesc(
            UUID workspaceId,
            InvitationStatus status);

    List<WorkspaceInvitation>
        findAllByWorkspace_IdAndRecipient_IdAndStatus(
            UUID workspaceId,
            UUID recipientId,
            InvitationStatus status);

    Optional<WorkspaceInvitation>
        findByIdAndRecipient_Id(
            UUID id,
            UUID recipientId);

    Optional<WorkspaceInvitation>
        findByIdAndWorkspace_Id(
            UUID id,
            UUID workspaceId);
}
