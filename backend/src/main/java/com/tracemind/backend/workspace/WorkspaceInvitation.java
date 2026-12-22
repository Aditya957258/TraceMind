package com.tracemind.backend.workspace;

import com.tracemind.backend.security.UserAccount;
import jakarta.persistence.*;

import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import java.util.Objects;

@Entity
@Table(
    name = "workspace_invitations",
    indexes = {
        @Index(
            name = "idx_invitation_recipient",
            columnList = "recipient_id,status"
        ),
        @Index(
            name = "idx_invitation_workspace",
            columnList = "workspace_id,status"
        )
    }
)
public class WorkspaceInvitation {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "workspace_id",
        nullable = false,
        updatable = false
    )
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "recipient_id",
        nullable = false,
        updatable = false
    )
    private UserAccount recipient;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
        name = "inviter_id",
        nullable = false,
        updatable = false
    )
    private UserAccount inviter;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private WorkspaceRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvitationStatus status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, updatable = false)
    private Instant expiresAt;

    private Instant respondedAt;

    @Version
    private Long version;

    protected WorkspaceInvitation() {
    }

    WorkspaceInvitation(
            Workspace workspace,
            UserAccount recipient,
            UserAccount inviter,
            WorkspaceRole role) {

        this.workspace = Objects.requireNonNull(workspace);
        this.recipient = Objects.requireNonNull(recipient);
        this.inviter = Objects.requireNonNull(inviter);
        this.role = Objects.requireNonNull(role);

        if (role == WorkspaceRole.OWNER) {
            throw new IllegalArgumentException(
                    "Owner invitations are prohibited");
        }

        if (recipient.getId().equals(inviter.getId())) {
            throw new IllegalArgumentException(
                    "Self invitations are prohibited");
        }

        this.id = UUID.randomUUID();
        this.status = InvitationStatus.PENDING;
        this.createdAt = Instant.now();
        this.expiresAt = createdAt.plus(Duration.ofDays(7));
    }

    boolean isPendingAt(Instant now) {
        return status == InvitationStatus.PENDING
                && now.isBefore(expiresAt);
    }

    void respond(InvitationStatus next, Instant now) {

        Objects.requireNonNull(next);
        Objects.requireNonNull(now);

        if (status != InvitationStatus.PENDING
                || next == InvitationStatus.PENDING) {
            throw new IllegalStateException(
                    "Invalid invitation transition");
        }

        boolean expired = !now.isBefore(expiresAt);

        if (expired != (next == InvitationStatus.EXPIRED)) {
            throw new IllegalStateException(
                    "Invalid invitation expiration state");
        }

        status = next;
        respondedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspace.getId();
    }

    public UUID getRecipientId() {
        return recipient.getId();
    }

    public UUID getInviterId() {
        return inviter.getId();
    }

    public WorkspaceRole getRole() {
        return role;
    }

    public InvitationStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }
}
