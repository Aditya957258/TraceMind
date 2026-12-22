package com.tracemind.backend.workspace;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkspaceMemberRepository
        extends JpaRepository<WorkspaceMember, UUID> {

    Optional<WorkspaceMember> findByWorkspace_IdAndUser_Id(
            UUID workspaceId,
            UUID userId);

    List<WorkspaceMember> findAllByUser_IdOrderByJoinedAtAsc(
            UUID userId);

    List<WorkspaceMember> findAllByWorkspace_IdOrderByJoinedAtAsc(
            UUID workspaceId);

    long countByWorkspace_IdAndRole(
            UUID workspaceId,
            WorkspaceRole role);
}
