package com.tracemind.backend.workspace;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceActivitySummary(
        UUID id,
        UUID workspaceId,
        UUID actorId,
        WorkspaceEventType eventType,
        UUID resourceId,
        Instant createdAt) {

    static WorkspaceActivitySummary from(WorkspaceActivity event) {
        return new WorkspaceActivitySummary(
                event.getId(),
                event.getWorkspaceId(),
                event.getActorId(),
                event.getEventType(),
                event.getResourceId(),
                event.getCreatedAt());
    }
}
