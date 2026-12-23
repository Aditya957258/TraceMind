CREATE TABLE user_accounts (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    enabled BOOLEAN NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

ALTER TABLE projects
    ADD COLUMN owner_id UUID,
    ADD COLUMN repository_key VARCHAR(255);

CREATE INDEX idx_projects_owner
    ON projects(owner_id);

ALTER TABLE projects
    ADD CONSTRAINT uk_projects_owner_repository
    UNIQUE (owner_id, repository_key);
