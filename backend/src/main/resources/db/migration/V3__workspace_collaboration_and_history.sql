CREATE TABLE workspaces (
    id UUID PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT
);

CREATE TABLE workspace_members (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    user_id UUID NOT NULL,
    role VARCHAR(20) NOT NULL
        CHECK (role IN ('OWNER','ADMIN','MEMBER','VIEWER')),
    joined_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT,
    CONSTRAINT fk_member_workspace
        FOREIGN KEY (workspace_id) REFERENCES workspaces(id),
    CONSTRAINT fk_member_user
        FOREIGN KEY (user_id) REFERENCES user_accounts(id),
    CONSTRAINT uk_workspace_member
        UNIQUE (workspace_id, user_id)
);

CREATE INDEX idx_workspace_members_user
    ON workspace_members(user_id);

CREATE TABLE workspace_invitations (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces(id),
    recipient_id UUID NOT NULL REFERENCES user_accounts(id),
    inviter_id UUID NOT NULL REFERENCES user_accounts(id),
    role VARCHAR(20) NOT NULL
        CHECK (role IN ('OWNER','ADMIN','MEMBER','VIEWER')),
    status VARCHAR(20) NOT NULL
        CHECK (status IN (
            'PENDING','ACCEPTED','DECLINED','REVOKED','EXPIRED'
        )),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    responded_at TIMESTAMP WITH TIME ZONE,
    version BIGINT
);

CREATE INDEX idx_invitation_recipient
    ON workspace_invitations(recipient_id, status);

CREATE INDEX idx_invitation_workspace
    ON workspace_invitations(workspace_id, status);

CREATE TABLE workspace_projects (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(2000),
    repository_url VARCHAR(255) NOT NULL,
    repository_key VARCHAR(255) NOT NULL,
    added_by UUID NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT,
    CONSTRAINT fk_workspace_project_workspace
        FOREIGN KEY (workspace_id) REFERENCES workspaces(id),
    CONSTRAINT uk_workspace_project_repository
        UNIQUE (workspace_id, repository_key)
);

CREATE INDEX idx_workspace_projects_workspace
    ON workspace_projects(workspace_id);

CREATE TABLE analysis_reports (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    report_scope VARCHAR(16)
        CHECK (report_scope IN ('PERSONAL','TEAM')),
    analysis_type VARCHAR(40) NOT NULL
        CHECK (analysis_type IN (
            'REPOSITORY_INTELLIGENCE',
            'PULL_REQUEST_INTELLIGENCE',
            'CHANGE_RISK'
        )),
    repository VARCHAR(201) NOT NULL,
    reference VARCHAR(255),
    base_sha VARCHAR(40),
    head_sha VARCHAR(40),
    pull_request_number INTEGER,
    report_version VARCHAR(20) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    report_json TEXT NOT NULL
);

CREATE INDEX idx_reports_workspace_created
    ON analysis_reports(workspace_id, created_at);

CREATE INDEX idx_reports_workspace_repository
    ON analysis_reports(workspace_id, repository);

CREATE TABLE workspace_activities (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    actor_id UUID NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    resource_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_activity_workspace_created
    ON workspace_activities(workspace_id, created_at, id);

CREATE TABLE user_notifications (
    id UUID PRIMARY KEY,
    recipient_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    actor_id UUID NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    resource_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    read_at TIMESTAMP WITH TIME ZONE,
    version BIGINT
);

CREATE INDEX idx_notification_recipient_created
    ON user_notifications(recipient_id, created_at, id);

CREATE INDEX idx_notification_recipient_read
    ON user_notifications(recipient_id, read_at);

ALTER TABLE workspace_activities
    ADD CONSTRAINT ck_workspace_activity_event
    CHECK (event_type IN ('WORKSPACE_CREATED', 'WORKSPACE_RENAMED', 'INVITATION_RECEIVED', 'INVITATION_ACCEPTED', 'INVITATION_DECLINED', 'INVITATION_REVOKED', 'MEMBER_ROLE_CHANGED', 'MEMBER_REMOVED', 'REPOSITORY_ADDED', 'REPOSITORY_REMOVED', 'REPORT_GENERATED'));

ALTER TABLE user_notifications
    ADD CONSTRAINT ck_user_notification_event
    CHECK (event_type IN ('WORKSPACE_CREATED', 'WORKSPACE_RENAMED', 'INVITATION_RECEIVED', 'INVITATION_ACCEPTED', 'INVITATION_DECLINED', 'INVITATION_REVOKED', 'MEMBER_ROLE_CHANGED', 'MEMBER_REMOVED', 'REPOSITORY_ADDED', 'REPOSITORY_REMOVED', 'REPORT_GENERATED'));
