CREATE TABLE IF NOT EXISTS user_activity_log (
    id             VARCHAR(255)  PRIMARY KEY,
    created_at     TIMESTAMP     NOT NULL,
    actor_id       VARCHAR(255),
    actor_username VARCHAR(255),
    via            VARCHAR(16),
    via_name       VARCHAR(255),
    viewing_as     VARCHAR(255),
    verb           VARCHAR(64),
    record_type    VARCHAR(128),
    record_id      VARCHAR(255),
    record_name    VARCHAR(512),
    context        VARCHAR(512),
    summary        VARCHAR(1000),
    changes        JSONB,
    ip_address     VARCHAR(64)
);

CREATE INDEX IF NOT EXISTS idx_user_activity_log_created_at ON user_activity_log (created_at);
CREATE INDEX IF NOT EXISTS idx_user_activity_log_actor_id ON user_activity_log (actor_id);
CREATE INDEX IF NOT EXISTS idx_user_activity_log_record_type ON user_activity_log (record_type);
