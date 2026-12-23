package com.tracemind.backend.workspace;

import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceProjectService {

    private final WorkspaceProjectRepository projects;
    private final WorkspaceService authorization;
    private final EntityManager entityManager;
    private final WorkspaceEventService events;

    public WorkspaceProjectService(
            WorkspaceProjectRepository projects,
            WorkspaceService authorization,
            EntityManager entityManager,
            WorkspaceEventService events) {

        this.projects = projects;
        this.authorization = authorization;
        this.entityManager = entityManager;
        this.events = events;
    }

    @Transactional
    public WorkspaceProjectSummary create(
            String principal,
            UUID workspaceId,
            String name,
            String description,
            String repositoryUrl) {

        authorization.requireLockedPermission(
                principal,
                workspaceId,
                WorkspacePermission.WRITE);

        String validName = validateText(name, 255, true);

        String validDescription =
                validateText(description, 2000, false);

        String canonicalUrl =
                normalizeRepositoryUrl(repositoryUrl);

        String repositoryKey =
                canonicalUrl.toLowerCase(Locale.ROOT);

        if (projects.existsByWorkspace_IdAndRepositoryKey(
                workspaceId, repositoryKey)) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Repository already exists in this workspace");
        }

        Workspace workspace = entityManager.getReference(
                Workspace.class, workspaceId);

        WorkspaceProject project = new WorkspaceProject(
                workspace,
                validName,
                validDescription,
                canonicalUrl,
                UUID.fromString(principal));

        WorkspaceProject saved =
                projects.saveAndFlush(project);

        WorkspaceProjectSummary result =
                WorkspaceProjectSummary.from(saved);

        events.recordActivity(
                workspaceId,
                UUID.fromString(principal),
                WorkspaceEventType.REPOSITORY_ADDED,
                result.id());

        return result;
    }

    @Transactional(readOnly = true)
    public Page<WorkspaceProjectSummary> list(
            String principal,
            UUID workspaceId,
            int page,
            int size) {

        authorization.requirePermission(
                principal,
                workspaceId,
                WorkspacePermission.READ);

        if (page < 0 || page > 1000
                || size < 1 || size > 50) {

            throw badRequest("Invalid pagination");
        }

        return projects
                .findAllByWorkspace_IdOrderByCreatedAtDescIdDesc(
                        workspaceId,
                        PageRequest.of(page, size))
                .map(WorkspaceProjectSummary::from);
    }

    @Transactional(readOnly = true)
    public WorkspaceProjectSummary get(
            String principal,
            UUID workspaceId,
            UUID projectId) {

        authorization.requirePermission(
                principal,
                workspaceId,
                WorkspacePermission.READ);

        return WorkspaceProjectSummary.from(
                findProject(workspaceId, projectId));
    }

    @Transactional
    public void delete(
            String principal,
            UUID workspaceId,
            UUID projectId) {

        authorization.requireLockedPermission(
                principal,
                workspaceId,
                WorkspacePermission.MANAGE_REPOSITORIES);

        projects.delete(
                findProject(workspaceId, projectId));

        events.recordActivity(
                workspaceId,
                UUID.fromString(principal),
                WorkspaceEventType.REPOSITORY_REMOVED,
                projectId);
    }

    private WorkspaceProject findProject(
            UUID workspaceId,
            UUID projectId) {

        if (projectId == null) {
            throw notFound();
        }

        return projects.findByIdAndWorkspace_Id(
                projectId, workspaceId)
                .orElseThrow(
                        WorkspaceProjectService::notFound);
    }

    static String normalizeRepositoryUrl(String input) {

        if (input == null || input.length() > 2048) {
            throw badRequest("Invalid GitHub repository URL");
        }

        String value = input.strip();

        if (!value.matches(
                "https://github\\.com/"
                + "[A-Za-z0-9-]{1,100}/"
                + "[A-Za-z0-9_.-]{1,104}/?")) {

            throw badRequest("Invalid GitHub repository URL");
        }

        value = value.replaceFirst("/$", "")
                .replaceFirst("(?i)\\.git$", "");

        String repository = value.substring(
                value.lastIndexOf('/') + 1);

        if (repository.isBlank()
                || repository.equals(".")
                || repository.equals("..")
                || repository.length() > 100
                || value.length() > 255) {

            throw badRequest("Invalid GitHub repository URL");
        }

        return value;
    }

    private static String validateText(
            String input,
            int maximum,
            boolean required) {

        if (input == null) {

            if (required) {
                throw badRequest("Repository name is required");
            }

            return null;
        }

        String value = input.strip();

        if ((required && value.isBlank())
                || value.length() > maximum
                || value.codePoints().anyMatch(c ->
                        Character.isISOControl(c)
                        || Character.getType(c) == Character.FORMAT
                        || Character.getType(c) == Character.SURROGATE
                        || Character.getType(c) == Character.LINE_SEPARATOR
                        || Character.getType(c) == Character.PARAGRAPH_SEPARATOR)) {

            throw badRequest("Invalid repository metadata");
        }

        return value;
    }

    private static ResponseStatusException badRequest(
            String message) {

        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException notFound() {

        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Workspace repository not found");
    }
}
