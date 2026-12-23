package com.tracemind.backend.workspace;

import com.tracemind.backend.security.AccountRegistrationService;
import com.tracemind.backend.security.RegistrationRequest;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:notification_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class WorkspaceNotificationIntegrationTest {

    @Autowired
    private WorkspaceService workspaces;

    @Autowired
    private WorkspaceCollaborationService collaboration;

    @Autowired
    private WorkspaceNotificationService notifications;

    @Autowired
    private WorkspaceEventService events;

    @Autowired
    private AccountRegistrationService registration;

    @Autowired
    private TransactionTemplate transactions;

    private record Account(String principal, String email) {
        UUID id() {
            return UUID.fromString(principal);
        }
    }

    private Account account() {
        String email = UUID.randomUUID() + "@example.test";

        var registered = registration.register(
                new RegistrationRequest(
                        email,
                        "Notification Test User",
                        "WorkspaceTest123"));

        return new Account(
                registered.id().toString(), email);
    }

    private void assertStatus(
            HttpStatus expected,
            org.junit.jupiter.api.function.Executable action) {

        var failure = assertThrows(
                ResponseStatusException.class, action);

        assertEquals(expected, failure.getStatusCode());
    }

    @Test
    void recordsWorkspaceCreationAndRename() {
        var owner = account();

        var workspace = workspaces.create(
                owner.principal(), "Original");

        workspaces.rename(
                owner.principal(), workspace.id(), "Updated");

        var activity = notifications.activity(
                owner.principal(), workspace.id(), 0, 20);

        assertEquals(2, activity.getTotalElements());

        assertTrue(activity.getContent().stream().anyMatch(
                event -> event.eventType()
                        == WorkspaceEventType.WORKSPACE_CREATED));

        assertTrue(activity.getContent().stream().anyMatch(
                event -> event.eventType()
                        == WorkspaceEventType.WORKSPACE_RENAMED));
    }

    @Test
    void unchangedNameDoesNotCreateDuplicateActivity() {
        var owner = account();

        var workspace = workspaces.create(
                owner.principal(), "Team");

        workspaces.rename(
                owner.principal(), workspace.id(), "Team");

        assertEquals(1, notifications.activity(
                owner.principal(), workspace.id(), 0, 20)
                .getTotalElements());
    }

    @Test
    void invitationCreatesPrivateNotification() {
        var owner = account();
        var recipient = account();
        var outsider = account();

        var workspace = workspaces.create(
                owner.principal(), "Private Team");

        var invitation = collaboration.invite(
                owner.principal(),
                workspace.id(),
                recipient.email(),
                WorkspaceRole.VIEWER);

        var result = notifications.notifications(
                recipient.principal(), 0, 20);

        assertEquals(1, result.getTotalElements());

        var notification = result.getContent().getFirst();

        assertEquals(
                WorkspaceEventType.INVITATION_RECEIVED,
                notification.eventType());

        assertEquals(invitation.id(), notification.resourceId());
        assertEquals(workspace.id(), notification.workspaceId());
        assertEquals(owner.id(), notification.actorId());
        assertNull(notification.readAt());

        assertEquals(1, notifications.unreadCount(
                recipient.principal()));

        assertEquals(0, notifications.unreadCount(
                outsider.principal()));

        assertEquals(0, notifications.unreadCount(
                owner.principal()));
    }

    @Test
    void preventsReadingAnotherUsersNotification() {
        var owner = account();
        var recipient = account();
        var outsider = account();

        var workspace = workspaces.create(
                owner.principal(), "Team");

        collaboration.invite(
                owner.principal(),
                workspace.id(),
                recipient.email(),
                WorkspaceRole.MEMBER);

        var notification = notifications.notifications(
                recipient.principal(), 0, 20)
                .getContent().getFirst();

        assertStatus(HttpStatus.NOT_FOUND,
                () -> notifications.markRead(
                        outsider.principal(), notification.id()));

        assertEquals(1, notifications.unreadCount(
                recipient.principal()));
    }

    @Test
    void markReadIsIdempotent() {
        var owner = account();
        var recipient = account();

        var workspace = workspaces.create(
                owner.principal(), "Team");

        collaboration.invite(
                owner.principal(),
                workspace.id(),
                recipient.email(),
                WorkspaceRole.MEMBER);

        var notification = notifications.notifications(
                recipient.principal(), 0, 20)
                .getContent().getFirst();

        var first = notifications.markRead(
                recipient.principal(), notification.id());

        var second = notifications.markRead(
                recipient.principal(), notification.id());

        assertNotNull(first.readAt());
        assertEquals(first.readAt(), second.readAt());

        assertEquals(0, notifications.unreadCount(
                recipient.principal()));
    }

    @Test
    void outsiderCannotReadWorkspaceActivity() {
        var owner = account();
        var outsider = account();

        var workspace = workspaces.create(
                owner.principal(), "Private");

        assertStatus(HttpStatus.NOT_FOUND,
                () -> notifications.activity(
                        outsider.principal(),
                        workspace.id(), 0, 20));
    }

    @Test
    void viewerCanReadActivityUntilRemoved() {
        var owner = account();
        var viewer = account();

        var workspace = workspaces.create(
                owner.principal(), "Team");

        var invitation = collaboration.invite(
                owner.principal(),
                workspace.id(),
                viewer.email(),
                WorkspaceRole.VIEWER);

        collaboration.accept(
                viewer.principal(), invitation.id());

        assertEquals(2, notifications.activity(
                viewer.principal(), workspace.id(), 0, 20)
                .getTotalElements());

        assertEquals(1, notifications.unreadCount(
                owner.principal()));

        collaboration.removeMember(
                owner.principal(), workspace.id(), viewer.id());

        assertStatus(HttpStatus.NOT_FOUND,
                () -> notifications.activity(
                        viewer.principal(),
                        workspace.id(), 0, 20));

        assertTrue(notifications.notifications(
                viewer.principal(), 0, 20)
                .getContent().stream().anyMatch(
                        notification -> notification.eventType()
                                == WorkspaceEventType.MEMBER_REMOVED));
    }

    @Test
    void rolledBackEventsAreNotPersisted() {
        var owner = account();
        var recipient = account();

        var workspace = workspaces.create(
                owner.principal(), "Team");

        transactions.executeWithoutResult(status -> {
            events.recordActivity(
                    workspace.id(),
                    owner.id(),
                    WorkspaceEventType.REPOSITORY_ADDED,
                    UUID.randomUUID());

            events.notifyUser(
                    recipient.id(),
                    workspace.id(),
                    owner.id(),
                    WorkspaceEventType.MEMBER_ROLE_CHANGED,
                    recipient.id());

            status.setRollbackOnly();
        });

        assertEquals(1, notifications.activity(
                owner.principal(), workspace.id(), 0, 20)
                .getTotalElements());

        assertEquals(0, notifications.unreadCount(
                recipient.principal()));
    }

    @Test
    void rejectsInvalidPagination() {
        var owner = account();

        var workspace = workspaces.create(
                owner.principal(), "Team");

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> notifications.notifications(
                        owner.principal(), -1, 20));

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> notifications.notifications(
                        owner.principal(), 0, 51));

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> notifications.activity(
                        owner.principal(),
                        workspace.id(), 1001, 20));
    }

    @Test
    void rejectsUnauthenticatedNotificationAccess() {
        assertStatus(HttpStatus.UNAUTHORIZED,
                () -> notifications.notifications(null, 0, 20));

        assertStatus(HttpStatus.UNAUTHORIZED,
                () -> notifications.unreadCount(null));

        assertStatus(HttpStatus.UNAUTHORIZED,
                () -> notifications.markRead(
                        null, UUID.randomUUID()));
    }

    @Test
    void concurrentMarkReadRequestsAreIdempotent()
            throws Exception {

        var owner = account();
        var recipient = account();

        var workspace = workspaces.create(
                owner.principal(), "Concurrent Team");

        collaboration.invite(
                owner.principal(),
                workspace.id(),
                recipient.email(),
                WorkspaceRole.MEMBER);

        var notification = notifications.notifications(
                recipient.principal(), 0, 20)
                .getContent().getFirst();

        int workers = 8;

        var executor =
                java.util.concurrent.Executors
                        .newFixedThreadPool(workers);

        var ready =
                new java.util.concurrent.CountDownLatch(workers);

        var start =
                new java.util.concurrent.CountDownLatch(1);

        var futures = new java.util.ArrayList<
                java.util.concurrent.Future<
                        UserNotificationSummary>>();

        try {
            for (int i = 0; i < workers; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();

                    if (!start.await(
                            10, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Start barrier timed out");
                    }

                    return notifications.markRead(
                            recipient.principal(),
                            notification.id());
                }));
            }

            assertTrue(ready.await(
                    10, java.util.concurrent.TimeUnit.SECONDS));

            start.countDown();

            var first = futures.getFirst().get(
                    20, java.util.concurrent.TimeUnit.SECONDS);

            assertNotNull(first.readAt());

            for (var future : futures) {
                var result = future.get(
                        20, java.util.concurrent.TimeUnit.SECONDS);

                assertEquals(notification.id(), result.id());

                assertEquals(
                        first.readAt().truncatedTo(
                            java.time.temporal.ChronoUnit.MILLIS),
                        result.readAt().truncatedTo(
                            java.time.temporal.ChronoUnit.MILLIS));
            }

            assertEquals(0, notifications.unreadCount(
                    recipient.principal()));

            var persisted = notifications.notifications(
                    recipient.principal(), 0, 20);

            assertEquals(1, persisted.getTotalElements());
            assertNotNull(
                    persisted.getContent().getFirst().readAt());

        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

}
