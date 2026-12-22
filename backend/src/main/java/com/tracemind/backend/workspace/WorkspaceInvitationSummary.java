package com.tracemind.backend.workspace;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceInvitationSummary(
        UUID id,
        UUID workspaceId,
        String workspaceName,
        UUID recipientId,
        UUID inviterId,
        WorkspaceRole role,
        InvitationStatus status,
        Instant createdAt,
        Instant expiresAt) {
}
