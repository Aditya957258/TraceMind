package com.tracemind.backend.workspace;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceSummary(
        UUID id,
        String name,
        WorkspaceRole role,
        Instant createdAt) {
}
