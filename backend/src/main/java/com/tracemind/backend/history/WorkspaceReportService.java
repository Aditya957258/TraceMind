package com.tracemind.backend.history;

import java.util.Map;
import java.util.UUID;
import java.util.NoSuchElementException;

import com.tracemind.backend.analysis.PullRequestIntelligenceService;
import com.tracemind.backend.workspace.WorkspacePermission;
import com.tracemind.backend.workspace.WorkspaceProjectService;
import com.tracemind.backend.workspace.WorkspaceService;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceReportService {

    private final WorkspaceService authorization;
    private final WorkspaceProjectService projects;
    private final PullRequestIntelligenceService intelligence;
    private final WorkspaceReportPersistence persistence;
    private final AnalysisReportService history;
    private final AnalysisReportComparisonService comparison;

    public WorkspaceReportService(
            WorkspaceService authorization,
            WorkspaceProjectService projects,
            PullRequestIntelligenceService intelligence,
            WorkspaceReportPersistence persistence,
            AnalysisReportService history,
            AnalysisReportComparisonService comparison) {

        this.authorization = authorization;
        this.projects = projects;
        this.intelligence = intelligence;
        this.persistence = persistence;
        this.history = history;
        this.comparison = comparison;
    }

    // No transaction or workspace lock during external analysis.
    public Map<String, Object> analyzePullRequest(
            String principal,
            UUID workspaceId,
            UUID projectId,
            int number,
            boolean includeAiReview) {

        authorization.requirePermission(
                principal, workspaceId,
                WorkspacePermission.WRITE);

        var project = projects.get(
                principal, workspaceId, projectId);

        if (number <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid pull request number");
        }

        String[] target = project.repositoryUrl()
                .substring("https://github.com/".length())
                .split("/", -1);

        var report = intelligence.analyze(
                target[0], target[1],
                number, includeAiReview);

        // Membership and project existence are checked again.
        return persistence.savePullRequest(
                principal, workspaceId,
                projectId, number, report);
    }

    @Transactional(readOnly = true)
    public Page<AnalysisReportSummary> list(
            String principal,
            UUID workspaceId,
            String repository,
            int page,
            int size) {

        authorization.requirePermission(
                principal, workspaceId,
                WorkspacePermission.READ);

        try {
            return history.listScoped(
                    workspaceId, ReportScope.TEAM,
                    repository, page, size);
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid report filters", failure);
        }
    }

    @Transactional(readOnly = true)
    public AnalysisReport get(
            String principal,
            UUID workspaceId,
            UUID reportId) {

        authorization.requirePermission(
                principal, workspaceId,
                WorkspacePermission.READ);

        return history.findScoped(
                workspaceId, ReportScope.TEAM, reportId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Report not found"));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> compare(
            String principal,
            UUID workspaceId,
            UUID previousReportId,
            UUID currentReportId) {

        authorization.requirePermission(
                principal, workspaceId,
                WorkspacePermission.READ);

        try {
            return comparison.compareScoped(
                    workspaceId, ReportScope.TEAM,
                    previousReportId, currentReportId);
        } catch (NoSuchElementException failure) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Report not found");
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Incompatible reports", failure);
        }
    }
}
