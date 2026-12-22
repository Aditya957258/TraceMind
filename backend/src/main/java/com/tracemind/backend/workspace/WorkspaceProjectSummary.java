package com.tracemind.backend.workspace;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceProjectSummary(
        UUID id,
        UUID workspaceId,
        String name,
        String description,
        String repositoryUrl,
        UUID addedBy,
        Instant createdAt) {

    static WorkspaceProjectSummary from(
            WorkspaceProject project) {

        return new WorkspaceProjectSummary(
                project.getId(),
                project.getWorkspaceId(),
                project.getName(),
                project.getDescription(),
                project.getRepositoryUrl(),
                project.getAddedBy(),
                project.getCreatedAt());
    }
}
