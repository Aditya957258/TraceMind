package com.tracemind.backend.workspace;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import java.util.Locale;
import java.util.Objects;

@Entity
@Table(
    name = "workspace_projects",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_workspace_project_repository",
            columnNames = {"workspace_id", "repository_key"}
        )
    },
    indexes = {
        @Index(
            name = "idx_workspace_projects_workspace",
            columnList = "workspace_id"
        )
    }
)
public class WorkspaceProject {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "workspace_id",
        nullable = false,
        updatable = false,
        foreignKey = @ForeignKey(
            name = "fk_workspace_project_workspace"
        )
    )
    private Workspace workspace;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(nullable = false, length = 255, updatable = false)
    private String repositoryUrl;

    @Column(
        name = "repository_key",
        nullable = false,
        length = 255,
        updatable = false
    )
    private String repositoryKey;

    @Column(nullable = false, updatable = false)
    private UUID addedBy;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private Long version;

    protected WorkspaceProject() {
    }

    WorkspaceProject(
            Workspace workspace,
            String name,
            String description,
            String repositoryUrl,
            UUID addedBy) {

        this.id = UUID.randomUUID();
        this.workspace = Objects.requireNonNull(workspace);
        this.name = Objects.requireNonNull(name);
        this.description = description;
        this.repositoryUrl = Objects.requireNonNull(repositoryUrl);
        this.repositoryKey =
                repositoryUrl.toLowerCase(Locale.ROOT);
        this.addedBy = Objects.requireNonNull(addedBy);
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspace.getId();
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getRepositoryUrl() {
        return repositoryUrl;
    }

    public UUID getAddedBy() {
        return addedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
