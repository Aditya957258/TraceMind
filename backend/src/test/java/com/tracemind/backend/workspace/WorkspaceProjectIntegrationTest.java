package com.tracemind.backend.workspace;

import java.util.UUID;

import com.tracemind.backend.security.AccountRegistrationService;
import com.tracemind.backend.security.RegistrationRequest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:workspace_project_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class WorkspaceProjectIntegrationTest {

    @Autowired
    private WorkspaceProjectService projects;

    @Autowired
    private WorkspaceService workspaces;

    @Autowired
    private WorkspaceCollaborationService collaboration;

    @Autowired
    private AccountRegistrationService registration;

    private record Account(String id, String email) {}

    private record Team(Account owner, UUID id) {}

    private Account account() {

        String email = UUID.randomUUID() + "@example.test";

        var user = registration.register(
                new RegistrationRequest(
                        email,
                        "Workspace Repository User",
                        "WorkspaceTest123"));

        return new Account(user.id().toString(), email);
    }

    private Team team() {

        Account owner = account();

        var workspace = workspaces.create(
                owner.id(), "Repository Team");

        return new Team(owner, workspace.id());
    }

    private Account join(Team team, WorkspaceRole role) {

        Account member = account();

        var invitation = collaboration.invite(
                team.owner().id(),
                team.id(),
                member.email(),
                role);

        collaboration.accept(
                member.id(), invitation.id());

        return member;
    }

    private WorkspaceProjectSummary create(
            Team team, String url) {

        return projects.create(
                team.owner().id(),
                team.id(),
                "TraceMind",
                "Shared repository",
                url);
    }

    private void expectStatus(int status, Runnable operation) {

        var failure = assertThrows(
                ResponseStatusException.class, operation::run);

        assertEquals(status, failure.getStatusCode().value());
    }

    @Test
    void createsAndReadsSharedRepository() {

        Team team = team();

        var project = create(
                team, "https://github.com/example/tracemind.git/");

        assertEquals(team.id(), project.workspaceId());

        assertEquals(
                "https://github.com/example/tracemind",
                project.repositoryUrl());

        assertEquals(
                UUID.fromString(team.owner().id()),
                project.addedBy());

        assertEquals(project, projects.get(
                team.owner().id(), team.id(), project.id()));

        assertEquals(1, projects.list(
                team.owner().id(), team.id(), 0, 20)
                .getTotalElements());
    }

    @Test
    void rejectsCaseInsensitiveDuplicateRepositories() {

        Team team = team();

        create(team, "https://github.com/example/TraceMind");

        expectStatus(409, () -> create(
                team, "https://github.com/EXAMPLE/tracemind.git"));

        assertEquals(1, projects.list(
                team.owner().id(), team.id(), 0, 20)
                .getTotalElements());
    }

    @Test
    void allowsSameRepositoryInDifferentWorkspaces() {

        Team first = team();
        Team second = team();

        String url = "https://github.com/example/tracemind";

        var one = create(first, url);
        var two = create(second, url);

        assertNotEquals(one.id(), two.id());
        assertNotEquals(one.workspaceId(), two.workspaceId());
    }

    @Test
    void preventsOutsiderRepositoryAccess() {

        Team team = team();
        Account outsider = account();

        var project = create(
                team, "https://github.com/example/private-team");

        expectStatus(404, () -> projects.list(
                outsider.id(), team.id(), 0, 20));

        expectStatus(404, () -> projects.get(
                outsider.id(), team.id(), project.id()));

        expectStatus(404, () -> projects.create(
                outsider.id(), team.id(),
                "Unauthorized", null,
                "https://github.com/example/other"));

        expectStatus(404, () -> projects.delete(
                outsider.id(), team.id(), project.id()));
    }

    @Test
    void preventsCrossWorkspaceProjectIdAccess() {

        Team first = team();
        Team second = team();

        var project = create(
                first, "https://github.com/example/tracemind");

        expectStatus(404, () -> projects.get(
                second.owner().id(), second.id(), project.id()));

        expectStatus(404, () -> projects.delete(
                second.owner().id(), second.id(), project.id()));
    }

    @Test
    void viewerCanReadButCannotModifyRepositories() {

        Team team = team();
        Account viewer = join(team, WorkspaceRole.VIEWER);

        var project = create(
                team, "https://github.com/example/tracemind");

        assertEquals(project, projects.get(
                viewer.id(), team.id(), project.id()));

        assertEquals(1, projects.list(
                viewer.id(), team.id(), 0, 20)
                .getTotalElements());

        expectStatus(403, () -> projects.create(
                viewer.id(), team.id(), "Forbidden", null,
                "https://github.com/example/other"));

        expectStatus(403, () -> projects.delete(
                viewer.id(), team.id(), project.id()));
    }

    @Test
    void memberCanAddButCannotDeleteRepositories() {

        Team team = team();
        Account member = join(team, WorkspaceRole.MEMBER);

        var project = projects.create(
                member.id(), team.id(), "Member Repository",
                null, "https://github.com/example/member");

        assertEquals(
                UUID.fromString(member.id()),
                project.addedBy());

        expectStatus(403, () -> projects.delete(
                member.id(), team.id(), project.id()));
    }

    @Test
    void adminCanDeleteSharedRepositories() {

        Team team = team();
        Account admin = join(team, WorkspaceRole.ADMIN);

        var project = create(
                team, "https://github.com/example/tracemind");

        projects.delete(
                admin.id(), team.id(), project.id());

        expectStatus(404, () -> projects.get(
                team.owner().id(), team.id(), project.id()));
    }

    @Test
    void removedMemberLosesRepositoryAccess() {

        Team team = team();
        Account member = join(team, WorkspaceRole.MEMBER);

        var project = create(
                team, "https://github.com/example/tracemind");

        collaboration.removeMember(
                team.owner().id(),
                team.id(),
                UUID.fromString(member.id()));

        expectStatus(404, () -> projects.get(
                member.id(), team.id(), project.id()));
    }

    @Test
    void rejectsInvalidRepositoryUrls() {

        Team team = team();

        for (String url : new String[] {
                "",
                "http://github.com/example/repo",
                "https://github.com.evil.test/example/repo",
                "https://github.com/example/repo/issues",
                "https://github.com/example/..",
                "https://github.com/example/repo?token=test",
                "https://github.com/example/repo#main",
                "https://gitlab.com/example/repo"
        }) {
            expectStatus(400, () -> create(team, url));
        }

        assertEquals(0, projects.list(
                team.owner().id(), team.id(), 0, 20)
                .getTotalElements());
    }

    @Test
    void rejectsInvalidRepositoryMetadata() {

        Team team = team();

        expectStatus(400, () -> projects.create(
                team.owner().id(), team.id(), " ",
                null, "https://github.com/example/repo"));

        expectStatus(400, () -> projects.create(
                team.owner().id(), team.id(), "a".repeat(256),
                null, "https://github.com/example/repo"));

        expectStatus(400, () -> projects.create(
                team.owner().id(), team.id(), "Repository",
                "a".repeat(2001),
                "https://github.com/example/repo"));
    }

    @Test
    void validatesPagination() {

        Team team = team();

        expectStatus(400, () -> projects.list(
                team.owner().id(), team.id(), -1, 20));

        expectStatus(400, () -> projects.list(
                team.owner().id(), team.id(), 0, 51));

        expectStatus(400, () -> projects.list(
                team.owner().id(), team.id(), 0, 0));

        expectStatus(400, () -> projects.list(
                team.owner().id(), team.id(), 1001, 20));
    }

    @Test
    void paginatesSharedRepositories() {

        Team team = team();

        create(team, "https://github.com/example/first");
        create(team, "https://github.com/example/second");

        var page = projects.list(
                team.owner().id(), team.id(), 0, 1);

        assertEquals(2, page.getTotalElements());
        assertEquals(1, page.getContent().size());
        assertTrue(page.hasNext());
    }
}
