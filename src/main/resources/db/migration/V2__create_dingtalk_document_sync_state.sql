ALTER TABLE dingtalk_export_document ADD COLUMN remote_updated_at DATETIME;
ALTER TABLE dingtalk_export_document ADD COLUMN remote_version VARCHAR(128);

CREATE TABLE dingtalk_document_sync_state (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    workspace_name VARCHAR(255) NOT NULL,
    dentry_uuid VARCHAR(128) NOT NULL,
    doc_name VARCHAR(512) NOT NULL,
    source_path_json TEXT NOT NULL,
    remote_updated_at DATETIME,
    remote_version VARCHAR(128),
    content_hash VARCHAR(128),
    local_path VARCHAR(1024),
    last_success_job_id VARCHAR(64),
    last_exported_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT uk_dingtalk_sync_workspace_dentry UNIQUE (workspace_name, dentry_uuid)
);

CREATE INDEX idx_dingtalk_sync_workspace ON dingtalk_document_sync_state (workspace_name);
CREATE INDEX idx_dingtalk_sync_updated_at ON dingtalk_document_sync_state (updated_at);
