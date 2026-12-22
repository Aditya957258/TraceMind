package com.tracemind.backend.workspace;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceMemberSummary(
        UUID userId,
        String displayName,
        WorkspaceRole role,
        Instant joinedAt) {
}
