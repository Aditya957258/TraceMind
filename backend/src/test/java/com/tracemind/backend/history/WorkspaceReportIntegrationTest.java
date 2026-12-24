package com.tracemind.backend.history;

import java.util.Map;
import java.util.UUID;

import com.tracemind.backend.analysis.PullRequestIntelligenceService;
import com.tracemind.backend.security.AccountRegistrationService;
import com.tracemind.backend.security.RegistrationRequest;
import com.tracemind.backend.workspace.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:workspace_report_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class WorkspaceReportIntegrationTest {

    @Autowired
    private WorkspaceReportService reports;

    @Autowired
    private WorkspaceService workspaces;

    @Autowired
    private WorkspaceProjectService projects;

    @Autowired
    private WorkspaceCollaborationService collaboration;

    @Autowired
    private AccountRegistrationService registration;

    @Autowired
    private AnalysisReportService history;

    @MockitoBean
    private PullRequestIntelligenceService intelligence;

    private record Account(String id, String email) {}

    private record Team(
            Account owner,
            UUID id,
            UUID projectId) {}

    private Account account() {

        String email = UUID.randomUUID() + "@example.test";

        var user = registration.register(
                new RegistrationRequest(
                        email,
                        "Workspace Report User",
                        "WorkspaceTest123"));

        return new Account(user.id().toString(), email);
    }

    private Team team() {

        Account owner = account();

        var workspace = workspaces.create(
                owner.id(), "Report Team");

        var project = projects.create(
                owner.id(),
                workspace.id(),
                "Demo",
                "Shared repository",
                "https://github.com/owner/repository");

        return new Team(
                owner, workspace.id(), project.id());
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

    private Map<String, Object> payload(String head) {

        return Map.of(
                "repository", "owner/repository",
                "analysisType", "PULL_REQUEST_INTELLIGENCE",
                "reportVersion", "1.0",
                "pullRequest", Map.of(
                        "number", 42,
                        "baseSha", "a".repeat(40),
                        "headSha", head.repeat(40)));
    }

    private UUID generate(Team team, Account actor) {

        var result = reports.analyzePullRequest(
                actor.id(), team.id(),
                team.projectId(), 42, true);

        assertEquals("SAVED", result.get("status"));

        return (UUID) result.get("reportId");
    }

    private void expectStatus(int status, Runnable operation) {

        var failure = assertThrows(
                ResponseStatusException.class,
                operation::run);

        assertEquals(
                status, failure.getStatusCode().value());
    }

    private void stubReport() {

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenReturn(payload("b"));
    }

    @Test
    void ownerGeneratesAndReadsTeamReport() {

        Team team = team();
        stubReport();

        UUID id = generate(team, team.owner());

        var saved = reports.get(
                team.owner().id(), team.id(), id);

        assertEquals(ReportScope.TEAM,
                saved.getReportScope());

        assertEquals("owner/repository",
                saved.getRepository());

        assertTrue(history.find(
                team.id(), id).isEmpty());

        assertEquals(1, reports.list(
                team.owner().id(), team.id(),
                null, 0, 20).getTotalElements());

        verify(intelligence, times(1)).analyze(
                "owner", "repository", 42, true);
    }

    @Test
    void memberCanGenerateAndAdminCanGenerate() {

        Team team = team();

        Account member = join(team, WorkspaceRole.MEMBER);
        Account admin = join(team, WorkspaceRole.ADMIN);

        stubReport();

        generate(team, member);
        generate(team, admin);

        assertEquals(2, reports.list(
                team.owner().id(), team.id(),
                null, 0, 20).getTotalElements());
    }

    @Test
    void viewerCanReadButCannotGenerate() {

        Team team = team();
        Account viewer = join(team, WorkspaceRole.VIEWER);

        stubReport();

        UUID id = generate(team, team.owner());

        assertEquals(id, reports.get(
                viewer.id(), team.id(), id).getId());

        assertEquals(1, reports.list(
                viewer.id(), team.id(),
                null, 0, 20).getTotalElements());

        clearInvocations(intelligence);

        expectStatus(403,
                () -> generate(team, viewer));

        verifyNoInteractions(intelligence);
    }

    @Test
    void outsiderCannotAccessReportsOrTriggerAnalysis() {

        Team team = team();
        Account outsider = account();

        stubReport();

        UUID id = generate(team, team.owner());

        clearInvocations(intelligence);

        expectStatus(404,
                () -> generate(team, outsider));

        expectStatus(404, () -> reports.get(
                outsider.id(), team.id(), id));

        expectStatus(404, () -> reports.list(
                outsider.id(), team.id(),
                null, 0, 20));

        expectStatus(404, () -> reports.compare(
                outsider.id(), team.id(),
                id, UUID.randomUUID()));

        verifyNoInteractions(intelligence);
    }

    @Test
    void rejectsCrossWorkspaceProjectAndReportIds() {

        Team first = team();
        Team second = team();

        stubReport();

        UUID id = generate(first, first.owner());

        clearInvocations(intelligence);

        expectStatus(404,
                () -> reports.analyzePullRequest(
                        second.owner().id(),
                        second.id(),
                        first.projectId(),
                        42, true));

        expectStatus(404, () -> reports.get(
                second.owner().id(),
                second.id(), id));

        verifyNoInteractions(intelligence);
    }

    @Test
    void rejectsInvalidPullRequestBeforeAnalysis() {

        Team team = team();

        expectStatus(400,
                () -> reports.analyzePullRequest(
                        team.owner().id(),
                        team.id(),
                        team.projectId(),
                        0, true));

        verifyNoInteractions(intelligence);
    }

    @Test
    void refusesPersistenceAfterMembershipRemoval() {

        Team team = team();
        Account member = join(team, WorkspaceRole.MEMBER);

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenAnswer(call -> {

                    assertFalse(
                        TransactionSynchronizationManager
                            .isActualTransactionActive());

                    collaboration.removeMember(
                            team.owner().id(),
                            team.id(),
                            UUID.fromString(member.id()));

                    return payload("b");
                });

        expectStatus(404,
                () -> generate(team, member));

        assertEquals(0, reports.list(
                team.owner().id(), team.id(),
                null, 0, 20).getTotalElements());
    }

    @Test
    void refusesPersistenceAfterRoleDemotion() {

        Team team = team();
        Account member = join(team, WorkspaceRole.MEMBER);

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenAnswer(call -> {

                    collaboration.changeRole(
                            team.owner().id(),
                            team.id(),
                            UUID.fromString(member.id()),
                            WorkspaceRole.VIEWER);

                    return payload("b");
                });

        expectStatus(403,
                () -> generate(team, member));

        assertEquals(0, reports.list(
                team.owner().id(), team.id(),
                null, 0, 20).getTotalElements());
    }

    @Test
    void refusesPersistenceAfterRepositoryRemoval() {

        Team team = team();

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenAnswer(call -> {

                    projects.delete(
                            team.owner().id(),
                            team.id(),
                            team.projectId());

                    return payload("b");
                });

        expectStatus(404,
                () -> generate(team, team.owner()));

        assertEquals(0, reports.list(
                team.owner().id(), team.id(),
                null, 0, 20).getTotalElements());
    }

    @Test
    void viewerCanCompareTeamReports() {

        Team team = team();
        Account viewer = join(team, WorkspaceRole.VIEWER);

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenReturn(payload("b"))
                .thenReturn(payload("c"));

        UUID previous = generate(team, team.owner());
        UUID current = generate(team, team.owner());

        var comparison = reports.compare(
                viewer.id(), team.id(),
                previous, current);

        assertEquals("1.0",
                comparison.get("comparisonVersion"));

        assertEquals(true,
                comparison.get("advisoryOnly"));
    }

    @Test
    void preventsPersonalReportAccessAndComparison() {

        Team team = team();
        stubReport();

        UUID teamReport = generate(team, team.owner());

        var personal = history.save(
                team.id(),
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                "owner/repository",
                null,
                "a".repeat(40),
                "b".repeat(40),
                42,
                "1.0",
                payload("b"));

        expectStatus(404, () -> reports.get(
                team.owner().id(),
                team.id(), personal.getId()));

        expectStatus(404, () -> reports.compare(
                team.owner().id(),
                team.id(),
                personal.getId(),
                teamReport));
    }

    @Test
    void rejectsMismatchedAnalysisMetadata() {

        Team team = team();

        when(intelligence.analyze(
                "owner", "repository", 42, true))
                .thenReturn(Map.of(
                        "repository", "different/repository",
                        "analysisType", "PULL_REQUEST_INTELLIGENCE",
                        "reportVersion", "1.0",
                        "pullRequest", Map.of(
                                "number", 42,
                                "baseSha", "a".repeat(40),
                                "headSha", "b".repeat(40))));

        assertThrows(IllegalStateException.class,
                () -> generate(team, team.owner()));

        assertEquals(0, reports.list(
                team.owner().id(), team.id(),
                null, 0, 20).getTotalElements());
    }
}
