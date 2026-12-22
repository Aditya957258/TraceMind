package com.tracemind.backend.history;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:report_scope_tests;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class ReportScopeIntegrationTest {

    @Autowired
    private AnalysisReportRepository repository;

    @Autowired
    private AnalysisReportService history;

    @Autowired
    private JdbcTemplate jdbc;

    private AnalysisReport create(
            UUID workspaceId,
            ReportScope scope,
            String name) {

        return repository.saveAndFlush(new AnalysisReport(
                workspaceId,
                scope,
                AnalysisType.PULL_REQUEST_INTELLIGENCE,
                name,
                null,
                "a".repeat(40),
                "b".repeat(40),
                1,
                "1.0",
                "{}"));
    }

    @Test
    void isolatesPersonalAndTeamReportsWithSameUuid() {

        UUID id = UUID.randomUUID();

        var personal = create(
                id, ReportScope.PERSONAL, "example/demo");

        var team = create(
                id, ReportScope.TEAM, "example/demo");

        assertTrue(history.find(
                id, personal.getId()).isPresent());

        assertTrue(history.find(
                id, team.getId()).isEmpty());

        assertTrue(history.findScoped(
                id, ReportScope.TEAM,
                team.getId()).isPresent());

        assertTrue(history.findScoped(
                id, ReportScope.TEAM,
                personal.getId()).isEmpty());
    }

    @Test
    void preventsCrossWorkspaceReportAccess() {

        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        var report = create(
                first, ReportScope.TEAM, "example/demo");

        assertTrue(history.findScoped(
                second, ReportScope.TEAM,
                report.getId()).isEmpty());
    }

    @Test
    void listsOnlyReportsWithinRequestedScope() {

        UUID id = UUID.randomUUID();

        var personal = create(
                id, ReportScope.PERSONAL, "example/demo");

        var team = create(
                id, ReportScope.TEAM, "example/demo");

        var personalPage = history.list(
                id, null, 0, 20);

        var teamPage = history.listScoped(
                id, ReportScope.TEAM, null, 0, 20);

        assertEquals(1, personalPage.getTotalElements());
        assertEquals(1, teamPage.getTotalElements());

        assertEquals(personal.getId(),
                personalPage.getContent().getFirst().getId());

        assertEquals(team.getId(),
                teamPage.getContent().getFirst().getId());
    }

    @Test
    void preservesLegacyPersonalReports() {

        UUID id = UUID.randomUUID();

        var report = create(
                id, ReportScope.PERSONAL, "example/demo");

        assertEquals(1, jdbc.update(
                "update analysis_reports set report_scope = null where id = ?",
                report.getId()));

        var legacy = history.find(id, report.getId())
                .orElseThrow();

        assertEquals(ReportScope.PERSONAL,
                legacy.getReportScope());

        assertTrue(history.findScoped(
                id, ReportScope.TEAM,
                report.getId()).isEmpty());

        assertEquals(1, history.list(
                id, null, 0, 20).getTotalElements());

        assertEquals(0, history.listScoped(
                id, ReportScope.TEAM,
                null, 0, 20).getTotalElements());
    }

    @Test
    void filtersTeamReportsByRepository() {

        UUID id = UUID.randomUUID();

        create(id, ReportScope.TEAM, "example/demo");
        create(id, ReportScope.TEAM, "example/other");
        create(id, ReportScope.PERSONAL, "example/demo");

        var result = history.listScoped(
                id, ReportScope.TEAM,
                "EXAMPLE/DEMO", 0, 20);

        assertEquals(1, result.getTotalElements());

        assertEquals("example/demo",
                result.getContent().getFirst().getRepository());
    }

    @Test
    void isolatesPullRequestHistoryByScope() {

        UUID id = UUID.randomUUID();

        var personal = create(
                id, ReportScope.PERSONAL, "example/demo");

        var team = create(
                id, ReportScope.TEAM, "example/demo");

        var personalHistory = history.listPullRequestHistory(
                id, "example/demo", 1, 0, 20);

        var teamHistory = history.listScopedPullRequestHistory(
                id, ReportScope.TEAM,
                "example/demo", 1, 0, 20);

        assertEquals(1, personalHistory.getTotalElements());
        assertEquals(1, teamHistory.getTotalElements());

        assertEquals(personal.getId(),
                personalHistory.getContent().getFirst().getId());

        assertEquals(team.getId(),
                teamHistory.getContent().getFirst().getId());
    }

    @Test
    void rejectsMissingScope() {

        UUID id = UUID.randomUUID();

        assertThrows(NullPointerException.class,
                () -> history.findScoped(
                        id, null, UUID.randomUUID()));

        assertThrows(NullPointerException.class,
                () -> history.listScoped(
                        id, null, null, 0, 20));
    }

    @Test
    void validatesScopedPagination() {

        UUID id = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> history.listScoped(
                        id, ReportScope.TEAM,
                        null, -1, 20));

        assertThrows(IllegalArgumentException.class,
                () -> history.listScoped(
                        id, ReportScope.TEAM,
                        null, 0, 51));
    }
}
