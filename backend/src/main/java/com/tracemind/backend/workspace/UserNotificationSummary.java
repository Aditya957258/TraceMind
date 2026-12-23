package com.tracemind.backend.workspace;

import java.time.Instant;
import java.util.UUID;

public record UserNotificationSummary(
        UUID id,
        UUID workspaceId,
        UUID actorId,
        WorkspaceEventType eventType,
        UUID resourceId,
        Instant createdAt,
        Instant readAt) {

    static UserNotificationSummary from(UserNotification notification) {
        return new UserNotificationSummary(
                notification.getId(),
                notification.getWorkspaceId(),
                notification.getActorId(),
                notification.getEventType(),
                notification.getResourceId(),
                notification.getCreatedAt(),
                notification.getReadAt());
    }
}
