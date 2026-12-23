package com.tracemind.backend.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
    name = "workspace_activities",
    indexes = {
        @Index(
            name = "idx_activity_workspace_created",
            columnList = "workspace_id,created_at,id"
        )
    }
)
public class WorkspaceActivity {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(nullable = false, updatable = false)
    private UUID actorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    private WorkspaceEventType eventType;

    @Column(updatable = false)
    private UUID resourceId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WorkspaceActivity() {
    }

    WorkspaceActivity(
            UUID workspaceId,
            UUID actorId,
            WorkspaceEventType eventType,
            UUID resourceId) {

        this.id = UUID.randomUUID();
        this.workspaceId = Objects.requireNonNull(workspaceId);
        this.actorId = Objects.requireNonNull(actorId);
        this.eventType = Objects.requireNonNull(eventType);
        this.resourceId = resourceId;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getWorkspaceId() { return workspaceId; }
    public UUID getActorId() { return actorId; }
    public WorkspaceEventType getEventType() { return eventType; }
    public UUID getResourceId() { return resourceId; }
    public Instant getCreatedAt() { return createdAt; }
}
