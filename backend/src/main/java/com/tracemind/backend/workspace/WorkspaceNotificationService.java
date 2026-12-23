package com.tracemind.backend.workspace;

import java.util.UUID;

import com.tracemind.backend.security.AccountAuthenticationService;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceNotificationService {

    private final WorkspaceActivityRepository activities;
    private final UserNotificationRepository notifications;
    private final WorkspaceService authorization;
    private final AccountAuthenticationService accounts;

    public WorkspaceNotificationService(
            WorkspaceActivityRepository activities,
            UserNotificationRepository notifications,
            WorkspaceService authorization,
            AccountAuthenticationService accounts) {

        this.activities = activities;
        this.notifications = notifications;
        this.authorization = authorization;
        this.accounts = accounts;
    }

    @Transactional(readOnly = true)
    public Page<WorkspaceActivitySummary> activity(
            String principal,
            UUID workspaceId,
            int page,
            int size) {

        authorization.requirePermission(
                principal,
                workspaceId,
                WorkspacePermission.READ);

        return activities
                .findAllByWorkspaceIdOrderByCreatedAtDescIdDesc(
                        workspaceId,
                        pagination(page, size))
                .map(WorkspaceActivitySummary::from);
    }

    @Transactional(readOnly = true)
    public Page<UserNotificationSummary> notifications(
            String principal,
            int page,
            int size) {

        UUID actor = activeUser(principal);

        return notifications
                .findAllByRecipientIdOrderByCreatedAtDescIdDesc(
                        actor,
                        pagination(page, size))
                .map(UserNotificationSummary::from);
    }

    @Transactional(readOnly = true)
    public long unreadCount(String principal) {
        return notifications.countByRecipientIdAndReadAtIsNull(
                activeUser(principal));
    }

    @Transactional
    public UserNotificationSummary markRead(
            String principal,
            UUID notificationId) {

        UUID actor = activeUser(principal);

        if (notificationId == null) {
            throw notFound();
        }

        UserNotification notification = notifications
                .findByIdAndRecipientId(notificationId, actor)
                .orElseThrow(WorkspaceNotificationService::notFound);

        notification.markRead();

        return UserNotificationSummary.from(notification);
    }

    private UUID activeUser(String principal) {

        if (principal == null || principal.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        return accounts.currentUser(principal).id();
    }

    private static PageRequest pagination(int page, int size) {

        if (page < 0 || page > 1000 || size < 1 || size > 50) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid pagination");
        }

        return PageRequest.of(page, size);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Notification not found");
    }
}
