-- V1 Baseline Schema (idempotent so existing hibernate-created PostgreSQL DBs upgrade cleanly)

CREATE TABLE IF NOT EXISTS app_users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    password VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_user_username ON app_users (username);

CREATE TABLE IF NOT EXISTS datasets (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    file_hash VARCHAR(64) NOT NULL,
    file_path VARCHAR(255) NOT NULL,
    row_count INTEGER NOT NULL,
    schema_version VARCHAR(20) NOT NULL,
    uploaded_by BIGINT NOT NULL REFERENCES app_users (id),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS pipeline_runs (
    id BIGSERIAL PRIMARY KEY,
    dataset_id BIGINT NOT NULL REFERENCES datasets (id),
    status VARCHAR(20) NOT NULL,
    min_accuracy_threshold DOUBLE PRECISION NOT NULL,
    achieved_accuracy DOUBLE PRECISION,
    baseline_accuracy DOUBLE PRECISION,
    docker_image_tag VARCHAR(100),
    git_commit_sha VARCHAR(40),
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    failure_reason VARCHAR(500),
    triggered_by BIGINT NOT NULL REFERENCES app_users (id),
    started_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_pipeline_status ON pipeline_runs (status);
CREATE INDEX IF NOT EXISTS idx_pipeline_active ON pipeline_runs (is_active);

CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGSERIAL PRIMARY KEY,
    actor_username VARCHAR(50) NOT NULL,
    action VARCHAR(50) NOT NULL,
    target_id VARCHAR(50),
    details VARCHAR(500),
    timestamp TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_audit_timestamp ON audit_logs (timestamp);
