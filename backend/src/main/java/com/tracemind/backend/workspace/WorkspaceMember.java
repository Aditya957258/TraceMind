package com.tracemind.backend.workspace;

import com.tracemind.backend.security.UserAccount;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;

@Entity
@Table(
    name = "workspace_members",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_workspace_member",
            columnNames = {"workspace_id", "user_id"}
        )
    },
    indexes = {
        @Index(
            name = "idx_workspace_members_user",
            columnList = "user_id"
        )
    }
)
public class WorkspaceMember {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "workspace_id",
        nullable = false,
        updatable = false,
        foreignKey = @ForeignKey(name = "fk_member_workspace")
    )
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "user_id",
        nullable = false,
        updatable = false,
        foreignKey = @ForeignKey(name = "fk_member_user")
    )
    private UserAccount user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WorkspaceRole role;

    @Column(nullable = false, updatable = false)
    private Instant joinedAt;

    @Version
    private Long version;

    protected WorkspaceMember() {
    }

    WorkspaceMember(
            Workspace workspace,
            UserAccount user,
            WorkspaceRole role) {

        this.id = UUID.randomUUID();
        this.workspace = Objects.requireNonNull(workspace);
        this.user = Objects.requireNonNull(user);
        this.role = Objects.requireNonNull(role);
        this.joinedAt = Instant.now();
    }

    void changeRole(WorkspaceRole next) {

        Objects.requireNonNull(next);

        if (role == WorkspaceRole.OWNER
                || next == WorkspaceRole.OWNER) {
            throw new IllegalArgumentException(
                    "Owner role cannot be modified");
        }

        role = next;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspace.getId();
    }

    public UUID getUserId() {
        return user.getId();
    }

    public WorkspaceRole getRole() {
        return role;
    }

    public Instant getJoinedAt() {
        return joinedAt;
    }
}
