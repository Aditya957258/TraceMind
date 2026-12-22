package com.tracemind.backend.workspace;

import com.tracemind.backend.security.AccountRegistrationService;
import com.tracemind.backend.security.RegistrationRequest;
import com.tracemind.backend.security.UserAccount;

import jakarta.persistence.EntityManager;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:workspace_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class WorkspaceIntegrationTest {

    @Autowired
    private WorkspaceService service;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceMemberRepository members;

    @Autowired
    private AccountRegistrationService registration;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private String account() {
        return registration.register(
                new RegistrationRequest(
                        UUID.randomUUID() + "@example.test",
                        "Workspace Test User",
                        "WorkspaceTest123"))
                .id().toString();
    }

    private void addMember(
            UUID workspaceId,
            String principal,
            WorkspaceRole role) {

        transactions.executeWithoutResult(status -> {
            Workspace workspace =
                    workspaces.findById(workspaceId)
                            .orElseThrow();

            UserAccount user = entityManager.getReference(
                    UserAccount.class,
                    UUID.fromString(principal));

            members.saveAndFlush(
                    new WorkspaceMember(
                            workspace, user, role));
        });
    }

    private void assertStatus(
            HttpStatus expected,
            org.junit.jupiter.api.function.Executable action) {

        ResponseStatusException failure = assertThrows(
                ResponseStatusException.class, action);

        assertEquals(expected, failure.getStatusCode());
    }

    @Test
    void createsWorkspaceWithExactlyOneOwner() {

        String owner = account();

        WorkspaceSummary workspace =
                service.create(owner, "Engineering");

        assertNotNull(workspace.id());
        assertEquals("Engineering", workspace.name());
        assertEquals(WorkspaceRole.OWNER, workspace.role());

        assertEquals(1L,
                members.countByWorkspace_IdAndRole(
                        workspace.id(), WorkspaceRole.OWNER));

        assertTrue(workspaces.existsById(workspace.id()));
    }

    @Test
    void listsOnlyAuthorizedWorkspaces() {

        String first = account();
        String second = account();

        WorkspaceSummary own =
                service.create(first, "First Team");

        WorkspaceSummary other =
                service.create(second, "Second Team");

        var result = service.list(first);

        assertEquals(1, result.size());
        assertEquals(own.id(), result.getFirst().id());
        assertNotEquals(other.id(), result.getFirst().id());
    }

    @Test
    void ownerCanReadWorkspace() {

        String owner = account();
        var workspace = service.create(owner, "Team");

        assertEquals(workspace,
                service.get(owner, workspace.id()));
    }

    @Test
    void nonMemberCannotReadWorkspace() {

        String owner = account();
        String outsider = account();
        var workspace = service.create(owner, "Private Team");

        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.get(outsider, workspace.id()));
    }

    @Test
    void nonMemberCannotRenameWorkspace() {

        String owner = account();
        String outsider = account();
        var workspace = service.create(owner, "Original");

        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.rename(
                        outsider, workspace.id(), "Changed"));

        assertEquals("Original",
                service.get(owner, workspace.id()).name());
    }

    @Test
    void ownerCanRenameWorkspace() {

        String owner = account();
        var workspace = service.create(owner, "Original");

        service.rename(owner, workspace.id(), "Updated");

        assertEquals("Updated",
                service.get(owner, workspace.id()).name());
    }

    @Test
    void adminCanRenameWorkspace() {

        String owner = account();
        String admin = account();
        var workspace = service.create(owner, "Original");

        addMember(workspace.id(), admin, WorkspaceRole.ADMIN);

        service.rename(admin, workspace.id(), "Updated");

        assertEquals("Updated",
                service.get(owner, workspace.id()).name());
    }

    @Test
    void memberCannotRenameWorkspace() {

        String owner = account();
        String member = account();
        var workspace = service.create(owner, "Team");

        addMember(workspace.id(), member, WorkspaceRole.MEMBER);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.rename(
                        member, workspace.id(), "Changed"));
    }

    @Test
    void viewerCanReadButCannotWrite() {

        String owner = account();
        String viewer = account();
        var workspace = service.create(owner, "Team");

        addMember(workspace.id(), viewer, WorkspaceRole.VIEWER);

        assertEquals(WorkspaceRole.VIEWER,
                service.requirePermission(
                        viewer, workspace.id(),
                        WorkspacePermission.READ));

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.requirePermission(
                        viewer, workspace.id(),
                        WorkspacePermission.WRITE));
    }

    @Test
    void memberCanWriteButCannotManageMembers() {

        String owner = account();
        String member = account();
        var workspace = service.create(owner, "Team");

        addMember(workspace.id(), member, WorkspaceRole.MEMBER);

        assertEquals(WorkspaceRole.MEMBER,
                service.requirePermission(
                        member, workspace.id(),
                        WorkspacePermission.WRITE));

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.requirePermission(
                        member, workspace.id(),
                        WorkspacePermission.MANAGE_MEMBERS));
    }

    @Test
    void adminCannotDeleteWorkspace() {

        String owner = account();
        String admin = account();
        var workspace = service.create(owner, "Team");

        addMember(workspace.id(), admin, WorkspaceRole.ADMIN);

        assertStatus(HttpStatus.FORBIDDEN,
                () -> service.requirePermission(
                        admin, workspace.id(),
                        WorkspacePermission.DELETE_WORKSPACE));
    }

    @Test
    void duplicateMembershipIsRejectedByDatabase() {

        String owner = account();
        var workspace = service.create(owner, "Team");

        assertThrows(DataIntegrityViolationException.class,
                () -> addMember(
                        workspace.id(),
                        owner,
                        WorkspaceRole.MEMBER));

        assertEquals(1,
                members.findAllByWorkspace_IdOrderByJoinedAtAsc(
                        workspace.id()).size());
    }

    @Test
    void invalidWorkspaceNamesAreRejected() {

        String owner = account();

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> service.create(owner, null));

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> service.create(owner, "   "));

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> service.create(owner, "A".repeat(101)));

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> service.create(owner, "Team\nName"));

        assertTrue(service.list(owner).isEmpty());
    }

    @Test
    void unauthenticatedUserCannotCreateWorkspace() {

        assertStatus(HttpStatus.UNAUTHORIZED,
                () -> service.create(null, "Team"));
    }

    @Test
    void disabledAccountCannotAccessWorkspace() {

        String owner = account();
        var workspace = service.create(owner, "Team");

        jdbc.update(
                "UPDATE user_accounts SET enabled = false WHERE id = ?",
                UUID.fromString(owner));

        assertStatus(HttpStatus.UNAUTHORIZED,
                () -> service.get(owner, workspace.id()));
    }

    @Test
    void unknownWorkspaceReturnsNotFound() {

        String user = account();

        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.get(user, UUID.randomUUID()));
    }

    @Test
    void roleManagementPreventsPrivilegeEscalation() {

        assertTrue(WorkspaceRole.OWNER.canManageRole(
                WorkspaceRole.ADMIN));

        assertFalse(WorkspaceRole.ADMIN.canManageRole(
                WorkspaceRole.ADMIN));

        assertFalse(WorkspaceRole.ADMIN.canManageRole(
                WorkspaceRole.OWNER));

        assertTrue(WorkspaceRole.ADMIN.canManageRole(
                WorkspaceRole.MEMBER));

        assertFalse(WorkspaceRole.MEMBER.canManageRole(
                WorkspaceRole.VIEWER));

        assertFalse(WorkspaceRole.OWNER.canManageRole(
                WorkspaceRole.OWNER));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private WorkspaceCollaborationService collaboration;

    private record TeamFixture(
            String owner,
            java.util.UUID workspaceId) {
    }

    private TeamFixture team() {
        String owner = account();

        return new TeamFixture(
                owner,
                service.create(owner, "Collaboration Team").id());
    }

    private String emailOf(String accountId) {
        return jdbc.queryForObject(
                "SELECT email FROM user_accounts WHERE id = ?",
                String.class,
                java.util.UUID.fromString(accountId));
    }

    private WorkspaceInvitationSummary invite(
            TeamFixture team,
            String recipient,
            WorkspaceRole role) {

        return collaboration.invite(
                team.owner(),
                team.workspaceId(),
                emailOf(recipient),
                role);
    }

    private void join(
            TeamFixture team,
            String recipient,
            WorkspaceRole role) {

        collaboration.accept(
                recipient,
                invite(team, recipient, role).id());
    }

    private void expectStatus(
            int expected,
            Runnable operation) {

        var failure = assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                operation::run);

        assertEquals(expected, failure.getStatusCode().value());
    }

    @Test
    void acceptsInvitationAndCreatesMembership() {

        var team = team();
        String recipient = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        assertEquals(InvitationStatus.PENDING, invitation.status());

        expectStatus(404, () ->
                service.get(recipient, team.workspaceId()));

        var accepted = collaboration.accept(
                recipient, invitation.id());

        assertEquals(InvitationStatus.ACCEPTED, accepted.status());

        assertEquals(WorkspaceRole.MEMBER,
                service.get(recipient, team.workspaceId()).role());

        assertEquals(2, collaboration.listMembers(
                team.owner(), team.workspaceId()).size());

        assertTrue(collaboration.inbox(recipient).isEmpty());
    }

    @Test
    void rejectsDuplicatePendingInvitation() {

        var team = team();
        String recipient = account();

        invite(team, recipient, WorkspaceRole.MEMBER);

        expectStatus(409, () ->
                invite(team, recipient, WorkspaceRole.VIEWER));
    }

    @Test
    void rejectsInvitationReplay() {

        var team = team();
        String recipient = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        collaboration.accept(recipient, invitation.id());

        expectStatus(409, () ->
                collaboration.accept(recipient, invitation.id()));

        assertEquals(2, collaboration.listMembers(
                team.owner(), team.workspaceId()).size());
    }

    @Test
    void preventsInvitationTheft() {

        var team = team();
        String recipient = account();
        String outsider = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        expectStatus(404, () ->
                collaboration.accept(outsider, invitation.id()));

        expectStatus(404, () ->
                collaboration.decline(outsider, invitation.id()));

        assertTrue(collaboration.inbox(outsider).isEmpty());

        assertEquals(1, collaboration.inbox(recipient).size());
    }

    @Test
    void decliningInvitationDoesNotCreateMembership() {

        var team = team();
        String recipient = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        assertEquals(InvitationStatus.DECLINED,
                collaboration.decline(
                        recipient, invitation.id()).status());

        expectStatus(409, () ->
                collaboration.accept(recipient, invitation.id()));

        expectStatus(404, () ->
                service.get(recipient, team.workspaceId()));
    }

    @Test
    void revokedInvitationCannotBeAccepted() {

        var team = team();
        String recipient = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        assertEquals(InvitationStatus.REVOKED,
                collaboration.revoke(
                        team.owner(),
                        team.workspaceId(),
                        invitation.id()).status());

        expectStatus(409, () ->
                collaboration.accept(recipient, invitation.id()));
    }

    @Test
    void rejectsExpiredInvitation() {

        var team = team();
        String recipient = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        assertEquals(1, jdbc.update(
                "UPDATE workspace_invitations "
                + "SET expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(
                        java.time.Instant.now().minusSeconds(60)),
                invitation.id()));

        assertTrue(collaboration.inbox(recipient).isEmpty());

        expectStatus(409, () ->
                collaboration.accept(recipient, invitation.id()));

        expectStatus(404, () ->
                service.get(recipient, team.workspaceId()));

        assertEquals(InvitationStatus.PENDING,
                invite(team, recipient, WorkspaceRole.MEMBER)
                        .status());
    }

    @Test
    void preventsUnauthorizedInvitations() {

        var team = team();
        String member = account();
        String viewer = account();
        String recipient = account();

        join(team, member, WorkspaceRole.MEMBER);
        join(team, viewer, WorkspaceRole.VIEWER);

        expectStatus(403, () ->
                collaboration.invite(
                        member, team.workspaceId(),
                        emailOf(recipient), WorkspaceRole.MEMBER));

        expectStatus(403, () ->
                collaboration.invite(
                        viewer, team.workspaceId(),
                        emailOf(recipient), WorkspaceRole.VIEWER));

        expectStatus(403, () ->
                invite(team, recipient, WorkspaceRole.OWNER));
    }

    @Test
    void adminCannotGrantAdministrativePrivileges() {

        var team = team();
        String admin = account();
        String recipient = account();

        join(team, admin, WorkspaceRole.ADMIN);

        expectStatus(403, () ->
                collaboration.invite(
                        admin, team.workspaceId(),
                        emailOf(recipient), WorkspaceRole.ADMIN));

        assertEquals(InvitationStatus.PENDING,
                collaboration.invite(
                        admin, team.workspaceId(),
                        emailOf(recipient), WorkspaceRole.MEMBER)
                        .status());
    }

    @Test
    void ownerCanChangeMemberRole() {

        var team = team();
        String member = account();

        join(team, member, WorkspaceRole.MEMBER);

        var changed = collaboration.changeRole(
                team.owner(),
                team.workspaceId(),
                java.util.UUID.fromString(member),
                WorkspaceRole.ADMIN);

        assertEquals(WorkspaceRole.ADMIN, changed.role());

        assertEquals(WorkspaceRole.ADMIN,
                service.get(member, team.workspaceId()).role());
    }

    @Test
    void protectsOwnerAndPreventsPrivilegeEscalation() {

        var team = team();
        String admin = account();
        String member = account();

        join(team, admin, WorkspaceRole.ADMIN);
        join(team, member, WorkspaceRole.MEMBER);

        expectStatus(403, () ->
                collaboration.changeRole(
                        admin, team.workspaceId(),
                        java.util.UUID.fromString(member),
                        WorkspaceRole.ADMIN));

        expectStatus(403, () ->
                collaboration.removeMember(
                        admin, team.workspaceId(),
                        java.util.UUID.fromString(team.owner())));

        expectStatus(403, () ->
                collaboration.changeRole(
                        team.owner(), team.workspaceId(),
                        java.util.UUID.fromString(member),
                        WorkspaceRole.OWNER));
    }

    @Test
    void removingMemberRevokesWorkspaceAccess() {

        var team = team();
        String member = account();

        join(team, member, WorkspaceRole.MEMBER);

        collaboration.removeMember(
                team.owner(),
                team.workspaceId(),
                java.util.UUID.fromString(member));

        expectStatus(404, () ->
                service.get(member, team.workspaceId()));

        expectStatus(404, () ->
                collaboration.listMembers(
                        member, team.workspaceId()));

        assertEquals(1, collaboration.listMembers(
                team.owner(), team.workspaceId()).size());
    }

    @Test
    void demotingAdminRevokesIssuedInvitations() {

        var team = team();
        String admin = account();
        String recipient = account();

        join(team, admin, WorkspaceRole.ADMIN);

        var invitation = collaboration.invite(
                admin, team.workspaceId(),
                emailOf(recipient), WorkspaceRole.MEMBER);

        collaboration.changeRole(
                team.owner(), team.workspaceId(),
                java.util.UUID.fromString(admin),
                WorkspaceRole.VIEWER);

        expectStatus(409, () ->
                collaboration.accept(recipient, invitation.id()));

        assertTrue(collaboration.inbox(recipient).isEmpty());
    }

    @Test
    void disabledInviterCannotGrantMembership() {

        var team = team();
        String recipient = account();

        var invitation = invite(
                team, recipient, WorkspaceRole.MEMBER);

        assertEquals(1, jdbc.update(
                "UPDATE user_accounts SET enabled = false WHERE id = ?",
                java.util.UUID.fromString(team.owner())));

        expectStatus(409, () ->
                collaboration.accept(recipient, invitation.id()));
    }

    @Test
    void concurrentInvitationsProduceOnlyOnePendingInvitation()
            throws Exception {

        var team = team();
        String recipient = account();

        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);

        java.util.concurrent.Callable<Integer> attempt = () -> {
            ready.countDown();

            if (!start.await(
                    10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("Start timeout");
            }

            try {
                invite(team, recipient, WorkspaceRole.MEMBER);
                return 201;
            } catch (
                org.springframework.web.server.ResponseStatusException ex
            ) {
                return ex.getStatusCode().value();
            }
        };

        try (var executor =
                java.util.concurrent.Executors.newFixedThreadPool(2)) {

            var first = executor.submit(attempt);
            var second = executor.submit(attempt);

            try {
                assertTrue(ready.await(
                        10, java.util.concurrent.TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }

            var results = java.util.List.of(
                    first.get(
                        20, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(
                        20, java.util.concurrent.TimeUnit.SECONDS));

            assertTrue(results.contains(201));
            assertTrue(results.contains(409));
        }

        assertEquals(1, collaboration.inbox(recipient).size());
    }


}
