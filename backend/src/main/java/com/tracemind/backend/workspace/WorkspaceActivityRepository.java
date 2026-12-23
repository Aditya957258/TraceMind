package com.tracemind.backend.workspace;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkspaceActivityRepository
        extends JpaRepository<WorkspaceActivity, UUID> {

    Page<WorkspaceActivity>
            findAllByWorkspaceIdOrderByCreatedAtDescIdDesc(
                    UUID workspaceId,
                    Pageable pageable);
}
