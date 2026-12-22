
package com.tracemind.backend.project;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;
import java.util.Locale;

@Entity
@Table(
    name = "projects",
    indexes = {
        @Index(name = "idx_projects_owner", columnList = "owner_id")
    },
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_projects_owner_repository",
            columnNames = {"owner_id", "repository_key"}
        )
    }
)
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", updatable = false)
    private UUID ownerId;

    @Column(nullable = false)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(nullable = false)
    private String repositoryUrl;

    @Column(
        name = "repository_key",
        length = 255,
        updatable = false
    )
    private String repositoryKey;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Project() {
    }

    public Project(
            UUID ownerId,
            String name,
            String description,
            String repositoryUrl) {

        this.ownerId = Objects.requireNonNull(ownerId);
        this.name = name;
        this.description = description;
        this.repositoryUrl = repositoryUrl;
        this.repositoryKey = repositoryUrl == null
                ? null
                : repositoryUrl.toLowerCase(Locale.ROOT);
    }

    public Long getId() {
        return id;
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

    public Instant getCreatedAt() {
        return createdAt;
    }
}
