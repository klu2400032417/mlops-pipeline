-- V2 SaaS Multi-User Upgrade Schema (PostgreSQL)

-- 1. Roles lookup table + migrate legacy ROLE_ENGINEER -> ROLE_USER
CREATE TABLE IF NOT EXISTS roles (
    name VARCHAR(30) PRIMARY KEY,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO roles (name, description) VALUES
    ('ROLE_USER', 'Primary end user: manages own projects, datasets, models, pipelines, predictions, API keys, and feedback'),
    ('ROLE_REVIEWER', 'Reviewer/supervisor: inspects models, metrics, diffs, Trivy scans, and approves/rejects production promotions'),
    ('ROLE_ADMIN', 'Operational administrator: manages users/roles, global audit trails, retention policies, and platform settings')
ON CONFLICT (name) DO NOTHING;

UPDATE app_users SET role = 'ROLE_USER' WHERE role = 'ROLE_ENGINEER';

ALTER TABLE app_users
    ALTER COLUMN role TYPE VARCHAR(30);

ALTER TABLE app_users
    ADD COLUMN IF NOT EXISTS email VARCHAR(150),
    ADD COLUMN IF NOT EXISTS active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP;

CREATE UNIQUE INDEX IF NOT EXISTS idx_user_email ON app_users (email) WHERE email IS NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_app_users_role'
    ) THEN
        ALTER TABLE app_users
            ADD CONSTRAINT fk_app_users_role FOREIGN KEY (role) REFERENCES roles (name);
    END IF;
END $$;

-- 2. Projects table (strict tenant/user boundary)
CREATE TABLE IF NOT EXISTS projects (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    description TEXT,
    owner_id BIGINT NOT NULL REFERENCES app_users (id) ON DELETE CASCADE,
    retention_days INTEGER NOT NULL DEFAULT 365,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_project_owner_name UNIQUE (owner_id, name)
);

CREATE INDEX IF NOT EXISTS idx_projects_owner ON projects (owner_id);

-- Backfill a Default Project for every existing user so legacy datasets/runs attach cleanly
INSERT INTO projects (name, description, owner_id)
SELECT 'Default Project', 'Auto-created during V2 migration for existing datasets and runs', u.id
FROM app_users u
WHERE NOT EXISTS (
    SELECT 1 FROM projects p WHERE p.owner_id = u.id AND p.name = 'Default Project'
);

-- 3. Extend datasets with multi-format provenance, lineage, PII & column selection
ALTER TABLE datasets
    ALTER COLUMN file_path TYPE VARCHAR(500);

ALTER TABLE datasets
    ADD COLUMN IF NOT EXISTS project_id BIGINT REFERENCES projects (id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS owner_id BIGINT REFERENCES app_users (id),
    ADD COLUMN IF NOT EXISTS parent_dataset_id BIGINT REFERENCES datasets (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS dataset_format VARCHAR(20) NOT NULL DEFAULT 'csv',
    ADD COLUMN IF NOT EXISTS mime_type VARCHAR(120),
    ADD COLUMN IF NOT EXISTS file_size_bytes BIGINT,
    ADD COLUMN IF NOT EXISTS source VARCHAR(255),
    ADD COLUMN IF NOT EXISTS license VARCHAR(120),
    ADD COLUMN IF NOT EXISTS collection_date DATE,
    ADD COLUMN IF NOT EXISTS schema_json TEXT,
    ADD COLUMN IF NOT EXISTS units VARCHAR(255),
    ADD COLUMN IF NOT EXISTS missing_value_rule VARCHAR(20) NOT NULL DEFAULT 'drop',
    ADD COLUMN IF NOT EXISTS retention_period VARCHAR(60) DEFAULT '365d',
    ADD COLUMN IF NOT EXISTS duplicate_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS pii_warning_json TEXT,
    ADD COLUMN IF NOT EXISTS pii_confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS target_column VARCHAR(150),
    ADD COLUMN IF NOT EXISTS feature_columns_json TEXT,
    ADD COLUMN IF NOT EXISTS dropped_columns_json TEXT,
    ADD COLUMN IF NOT EXISTS task_type VARCHAR(30),
    ADD COLUMN IF NOT EXISTS version INTEGER NOT NULL DEFAULT 1;

UPDATE datasets d
SET owner_id = d.uploaded_by
WHERE d.owner_id IS NULL;

UPDATE datasets d
SET project_id = p.id
FROM projects p
WHERE d.project_id IS NULL
  AND p.owner_id = d.uploaded_by
  AND p.name = 'Default Project';

-- Drop global uniqueness on file_hash (replace with per-owner + per-project uniqueness)
ALTER TABLE datasets DROP CONSTRAINT IF EXISTS datasets_file_hash_key;
ALTER TABLE datasets DROP CONSTRAINT IF EXISTS uk_dataset_file_hash;
DROP INDEX IF EXISTS idx_dataset_file_hash;

CREATE UNIQUE INDEX IF NOT EXISTS idx_dataset_owner_project_hash
    ON datasets (owner_id, project_id, file_hash);
CREATE INDEX IF NOT EXISTS idx_dataset_owner ON datasets (owner_id);
CREATE INDEX IF NOT EXISTS idx_dataset_project ON datasets (project_id);
CREATE INDEX IF NOT EXISTS idx_dataset_parent ON datasets (parent_dataset_id);

-- 4. Models registry table (platform-trained & BYOM)
CREATE TABLE IF NOT EXISTS models (
    id BIGSERIAL PRIMARY KEY,
    project_id BIGINT NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    owner_id BIGINT NOT NULL REFERENCES app_users (id),
    dataset_id BIGINT REFERENCES datasets (id) ON DELETE SET NULL,
    pipeline_run_id BIGINT REFERENCES pipeline_runs (id) ON DELETE SET NULL,
    name VARCHAR(150) NOT NULL,
    version INTEGER NOT NULL,
    origin_type VARCHAR(30) NOT NULL CHECK (origin_type IN ('PLATFORM_TRAINED', 'USER_UPLOADED')),
    task_type VARCHAR(30) NOT NULL CHECK (task_type IN ('CLASSIFICATION', 'REGRESSION', 'TEXT_CLASSIFICATION')),
    algorithm VARCHAR(120) NOT NULL,
    artifact_format VARCHAR(20) NOT NULL CHECK (artifact_format IN ('joblib', 'onnx', 'pkl')),
    artifact_path VARCHAR(500) NOT NULL,
    metadata_path VARCHAR(500),
    artifact_sha256 VARCHAR(64) NOT NULL,
    artifact_size_bytes BIGINT NOT NULL DEFAULT 0,
    metrics_json TEXT,
    primary_metric_name VARCHAR(40),
    primary_metric_value DOUBLE PRECISION,
    training_stats_json TEXT,
    feature_schema_json TEXT,
    trivy_summary_json TEXT,
    avg_latency_ms DOUBLE PRECISION,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_REVIEW'
        CHECK (status IN ('VALIDATING', 'PENDING_REVIEW', 'APPROVED', 'REJECTED', 'FAILED')),
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    reviewed_by BIGINT REFERENCES app_users (id),
    review_comment TEXT,
    reviewed_at TIMESTAMP,
    validation_report_json TEXT,
    security_warning_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_model_project_version UNIQUE (project_id, version)
);

CREATE INDEX IF NOT EXISTS idx_models_owner ON models (owner_id);
CREATE INDEX IF NOT EXISTS idx_models_project ON models (project_id);
CREATE INDEX IF NOT EXISTS idx_models_status ON models (status);
CREATE INDEX IF NOT EXISTS idx_models_active ON models (is_active);

-- 5. Extend pipeline_runs with project, training config, model link, metrics & Trivy summary
ALTER TABLE pipeline_runs
    ALTER COLUMN docker_image_tag TYPE VARCHAR(200),
    ALTER COLUMN failure_reason TYPE TEXT;

ALTER TABLE pipeline_runs
    ADD COLUMN IF NOT EXISTS project_id BIGINT REFERENCES projects (id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS model_id BIGINT REFERENCES models (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS baseline_model_id BIGINT REFERENCES models (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS algorithm VARCHAR(120),
    ADD COLUMN IF NOT EXISTS task_type VARCHAR(30),
    ADD COLUMN IF NOT EXISTS target_column VARCHAR(150),
    ADD COLUMN IF NOT EXISTS feature_columns_json TEXT,
    ADD COLUMN IF NOT EXISTS dropped_columns_json TEXT,
    ADD COLUMN IF NOT EXISTS missing_value_rule VARCHAR(20) DEFAULT 'drop',
    ADD COLUMN IF NOT EXISTS metrics_json TEXT,
    ADD COLUMN IF NOT EXISTS trivy_summary_json TEXT,
    ADD COLUMN IF NOT EXISTS dispatch_mode VARCHAR(30) DEFAULT 'GITHUB_ACTIONS';

UPDATE pipeline_runs pr
SET project_id = d.project_id
FROM datasets d
WHERE pr.project_id IS NULL
  AND pr.dataset_id = d.id;

CREATE INDEX IF NOT EXISTS idx_pipeline_project ON pipeline_runs (project_id);
CREATE INDEX IF NOT EXISTS idx_pipeline_triggered_by ON pipeline_runs (triggered_by);

-- 6. API keys table (scoped, hashed, revocable)
CREATE TABLE IF NOT EXISTS api_keys (
    id BIGSERIAL PRIMARY KEY,
    model_id BIGINT NOT NULL REFERENCES models (id) ON DELETE CASCADE,
    owner_id BIGINT NOT NULL REFERENCES app_users (id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL UNIQUE,
    scopes VARCHAR(120) NOT NULL DEFAULT 'predict:read',
    expires_at TIMESTAMP,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    revoked_at TIMESTAMP,
    last_used_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_api_keys_owner ON api_keys (owner_id);
CREATE INDEX IF NOT EXISTS idx_api_keys_model ON api_keys (model_id);

-- 7. Predictions table (stores live inference history, explainability, drift flags)
CREATE TABLE IF NOT EXISTS predictions (
    id BIGSERIAL PRIMARY KEY,
    model_id BIGINT REFERENCES models (id) ON DELETE SET NULL,
    project_id BIGINT REFERENCES projects (id) ON DELETE SET NULL,
    user_id BIGINT REFERENCES app_users (id) ON DELETE SET NULL,
    api_key_id BIGINT REFERENCES api_keys (id) ON DELETE SET NULL,
    model_version VARCHAR(120),
    input_features_json TEXT NOT NULL,
    prediction_json TEXT NOT NULL,
    confidence DOUBLE PRECISION,
    uncertainty DOUBLE PRECISION,
    latency_ms BIGINT NOT NULL,
    explanation_json TEXT,
    has_drift BOOLEAN NOT NULL DEFAULT FALSE,
    drift_summary_json TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_predictions_model ON predictions (model_id);
CREATE INDEX IF NOT EXISTS idx_predictions_user ON predictions (user_id);
CREATE INDEX IF NOT EXISTS idx_predictions_created ON predictions (created_at);

-- 8. Feedback / human override table (drives one-click retrain loop)
CREATE TABLE IF NOT EXISTS feedback (
    id BIGSERIAL PRIMARY KEY,
    prediction_id BIGINT NOT NULL REFERENCES predictions (id) ON DELETE CASCADE,
    model_id BIGINT REFERENCES models (id) ON DELETE SET NULL,
    dataset_id BIGINT REFERENCES datasets (id) ON DELETE SET NULL,
    submitted_by BIGINT NOT NULL REFERENCES app_users (id),
    corrected_label TEXT NOT NULL,
    notes TEXT,
    verified BOOLEAN NOT NULL DEFAULT FALSE,
    verified_by BIGINT REFERENCES app_users (id),
    verified_at TIMESTAMP,
    used_in_dataset_id BIGINT REFERENCES datasets (id) ON DELETE SET NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_feedback_model ON feedback (model_id);
CREATE INDEX IF NOT EXISTS idx_feedback_verified ON feedback (verified);
CREATE INDEX IF NOT EXISTS idx_feedback_dataset ON feedback (dataset_id);

-- 9. Drift alerts table
CREATE TABLE IF NOT EXISTS drift_alerts (
    id BIGSERIAL PRIMARY KEY,
    model_id BIGINT NOT NULL REFERENCES models (id) ON DELETE CASCADE,
    prediction_id BIGINT REFERENCES predictions (id) ON DELETE CASCADE,
    feature_name VARCHAR(150) NOT NULL,
    severity VARCHAR(20) NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    drift_type VARCHAR(30) NOT NULL CHECK (drift_type IN ('OUT_OF_RANGE', 'Z_SCORE', 'IQR_OUTLIER', 'UNSEEN_CATEGORY')),
    observed_value TEXT,
    expected_range TEXT,
    message TEXT NOT NULL,
    acknowledged BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_drift_alerts_model ON drift_alerts (model_id);
CREATE INDEX IF NOT EXISTS idx_drift_alerts_severity ON drift_alerts (severity);

-- 10. Audit logs enhancements
ALTER TABLE audit_logs
    ALTER COLUMN details TYPE TEXT,
    ALTER COLUMN action TYPE VARCHAR(80),
    ALTER COLUMN target_id TYPE VARCHAR(100);

ALTER TABLE audit_logs
    ADD COLUMN IF NOT EXISTS request_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS ip_address VARCHAR(64);

-- 11. Platform configuration table
CREATE TABLE IF NOT EXISTS app_config (
    config_key VARCHAR(100) PRIMARY KEY,
    config_value TEXT NOT NULL,
    description VARCHAR(500),
    updated_by VARCHAR(50),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO app_config (config_key, config_value, description, updated_by) VALUES
    ('max_upload_size_mb', '25', 'Maximum dataset or BYOM artifact upload size in MB', 'system'),
    ('default_min_accuracy', '0.80', 'Default minimum quality gate threshold for training pipelines', 'system'),
    ('default_retention_days', '365', 'Default retention period for datasets and prediction logs in days', 'system'),
    ('allow_pickle_byom', 'true', 'Allow .joblib/.pkl user-uploaded models after isolated validation and warning acceptance', 'system'),
    ('drift_zscore_threshold', '3.0', 'Z-score threshold to flag numeric feature drift alerts', 'system'),
    ('max_api_keys_per_model', '10', 'Maximum active API keys allowed per promoted model', 'system')
ON CONFLICT (config_key) DO NOTHING;
