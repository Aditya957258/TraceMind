package com.tracemind.backend.workspace;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkspaceProjectRepository
        extends JpaRepository<WorkspaceProject, UUID> {

    Page<WorkspaceProject>
        findAllByWorkspace_IdOrderByCreatedAtDescIdDesc(
            UUID workspaceId,
            Pageable pageable);

    Optional<WorkspaceProject> findByIdAndWorkspace_Id(
            UUID id,
            UUID workspaceId);

    boolean existsByWorkspace_IdAndRepositoryKey(
            UUID workspaceId,
            String repositoryKey);
}
