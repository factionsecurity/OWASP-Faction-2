CREATE TABLE IF NOT EXISTS user_access_log (
    id             VARCHAR(255) PRIMARY KEY,
    created_at     TIMESTAMP    NOT NULL,
    event          VARCHAR(32)  NOT NULL,
    method         VARCHAR(16),
    user_id        VARCHAR(255),
    username       VARCHAR(255),
    failure_reason VARCHAR(32),
    ip_address     VARCHAR(64),
    user_agent     VARCHAR(512)
);

CREATE INDEX IF NOT EXISTS idx_user_access_log_created_at ON user_access_log (created_at);
CREATE INDEX IF NOT EXISTS idx_user_access_log_user_id ON user_access_log (user_id);
