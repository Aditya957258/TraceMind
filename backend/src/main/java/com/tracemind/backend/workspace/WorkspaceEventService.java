package com.tracemind.backend.workspace;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceEventService {

    private final WorkspaceActivityRepository activities;
    private final UserNotificationRepository notifications;

    public WorkspaceEventService(
            WorkspaceActivityRepository activities,
            UserNotificationRepository notifications) {

        this.activities = activities;
        this.notifications = notifications;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordActivity(
            UUID workspaceId,
            UUID actorId,
            WorkspaceEventType type,
            UUID resourceId) {

        activities.save(new WorkspaceActivity(
                workspaceId,
                actorId,
                type,
                resourceId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void notifyUser(
            UUID recipientId,
            UUID workspaceId,
            UUID actorId,
            WorkspaceEventType type,
            UUID resourceId) {

        Objects.requireNonNull(recipientId);
        Objects.requireNonNull(actorId);

        if (recipientId.equals(actorId)) {
            return;
        }

        notifications.save(new UserNotification(
                recipientId,
                workspaceId,
                actorId,
                type,
                resourceId));
    }
}
