package com.tracemind.backend.history;

import java.util.Map;
import java.util.UUID;

import com.tracemind.backend.workspace.WorkspacePermission;
import com.tracemind.backend.workspace.WorkspaceProjectService;
import com.tracemind.backend.workspace.WorkspaceService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceReportPersistence {

    private final WorkspaceService authorization;
    private final WorkspaceProjectService projects;
    private final PullRequestWorkflowService workflow;

    public WorkspaceReportPersistence(
            WorkspaceService authorization,
            WorkspaceProjectService projects,
            PullRequestWorkflowService workflow) {

        this.authorization = authorization;
        this.projects = projects;
        this.workflow = workflow;
    }

    @Transactional
    public Map<String, Object> savePullRequest(
            String principal,
            UUID workspaceId,
            UUID projectId,
            int number,
            Map<String, Object> report) {

        authorization.requireLockedPermission(
                principal, workspaceId,
                WorkspacePermission.WRITE);

        var project = projects.get(
                principal, workspaceId, projectId);

        String[] target = project.repositoryUrl()
                .substring("https://github.com/".length())
                .split("/", -1);

        return workflow.persistScoped(
                workspaceId,
                ReportScope.TEAM,
                target[0],
                target[1],
                number,
                report);
    }
}
