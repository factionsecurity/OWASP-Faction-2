-- Audit log of super admins viewing the app as another role. A new table with no data to carry
-- over, so no table-exists guard (same approach as workflow_rename_tasks). Idempotent.
CREATE TABLE IF NOT EXISTS role_assumption_log (
    id                    varchar(255) PRIMARY KEY,
    user_id               varchar(255) NOT NULL,
    username              varchar(255) NOT NULL,
    action                varchar(255) NOT NULL,
    role_id               varchar(255),
    role_name             varchar(255),
    organization_id       varchar(255),
    organization_name     varchar(255),
    sub_organization_id   varchar(255),
    sub_organization_name varchar(255),
    created_at            timestamp(6) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_role_assumption_log_created_at
    ON role_assumption_log (created_at);
