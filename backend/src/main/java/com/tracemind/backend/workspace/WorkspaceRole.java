package com.tracemind.backend.workspace;

public enum WorkspaceRole {
    OWNER,
    ADMIN,
    MEMBER,
    VIEWER;

    public boolean canRead() {
        return true;
    }

    public boolean canWrite() {
        return this != VIEWER;
    }

    public boolean canManageRepositories() {
        return this == OWNER || this == ADMIN;
    }

    public boolean canManageMembers() {
        return this == OWNER || this == ADMIN;
    }

    public boolean canManageRole(WorkspaceRole target) {
        if (target == null || target == OWNER) {
            return false;
        }

        return this == OWNER
                || (this == ADMIN
                    && (target == MEMBER || target == VIEWER));
    }

    public boolean canDeleteWorkspace() {
        return this == OWNER;
    }
}
