package com.tracemind.backend.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(
    name = "user_notifications",
    indexes = {
        @Index(
            name = "idx_notification_recipient_created",
            columnList = "recipient_id,created_at,id"
        ),
        @Index(
            name = "idx_notification_recipient_read",
            columnList = "recipient_id,read_at"
        )
    }
)
public class UserNotification {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "recipient_id", nullable = false, updatable = false)
    private UUID recipientId;

    @Column(nullable = false, updatable = false)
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

    @Column(name = "read_at")
    private Instant readAt;

    @Version
    private Long version;

    protected UserNotification() {
    }

    UserNotification(
            UUID recipientId,
            UUID workspaceId,
            UUID actorId,
            WorkspaceEventType eventType,
            UUID resourceId) {

        this.id = UUID.randomUUID();
        this.recipientId = Objects.requireNonNull(recipientId);
        this.workspaceId = Objects.requireNonNull(workspaceId);
        this.actorId = Objects.requireNonNull(actorId);
        this.eventType = Objects.requireNonNull(eventType);
        this.resourceId = resourceId;
        this.createdAt = Instant.now();
    }

    void markRead() {
        if (readAt == null) {
            readAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getRecipientId() { return recipientId; }
    public UUID getWorkspaceId() { return workspaceId; }
    public UUID getActorId() { return actorId; }
    public WorkspaceEventType getEventType() { return eventType; }
    public UUID getResourceId() { return resourceId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
}
