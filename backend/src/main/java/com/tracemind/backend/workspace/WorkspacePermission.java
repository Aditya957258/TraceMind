package com.tracemind.backend.workspace;

public enum WorkspacePermission {
    READ,
    WRITE,
    MANAGE_REPOSITORIES,
    MANAGE_MEMBERS,
    DELETE_WORKSPACE;

    boolean allows(WorkspaceRole role) {
        return switch (this) {
            case READ -> role.canRead();
            case WRITE -> role.canWrite();
            case MANAGE_REPOSITORIES ->
                    role.canManageRepositories();
            case MANAGE_MEMBERS ->
                    role.canManageMembers();
            case DELETE_WORKSPACE ->
                    role.canDeleteWorkspace();
        };
    }
}
