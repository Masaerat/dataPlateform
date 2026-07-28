CREATE TABLE dingtalk_export_job (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_id VARCHAR(64) NOT NULL UNIQUE,
    operator_id VARCHAR(128) NOT NULL,
    wiki_path VARCHAR(1024) NOT NULL,
    workspace_name VARCHAR(255) NOT NULL,
    folder_path_json TEXT NOT NULL,
    include_subfolders BOOLEAN NOT NULL DEFAULT TRUE,
    output_directory VARCHAR(1024) NOT NULL,
    status VARCHAR(32) NOT NULL,
    total_docs INT NOT NULL DEFAULT 0,
    exported_docs INT NOT NULL DEFAULT 0,
    failed_docs INT NOT NULL DEFAULT 0,
    pending_docs INT NOT NULL DEFAULT 0,
    running_docs INT NOT NULL DEFAULT 0,
    message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL
);

CREATE INDEX idx_dingtalk_export_job_status ON dingtalk_export_job (status);
CREATE INDEX idx_dingtalk_export_job_created_at ON dingtalk_export_job (created_at);

CREATE TABLE dingtalk_export_document (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_id VARCHAR(64) NOT NULL,
    dentry_uuid VARCHAR(128) NOT NULL,
    doc_name VARCHAR(512) NOT NULL,
    source_path_json TEXT NOT NULL,
    local_path VARCHAR(1024),
    status VARCHAR(32) NOT NULL,
    retry_count INT NOT NULL DEFAULT 0,
    max_retry_count INT NOT NULL DEFAULT 0,
    dingtalk_task_id VARCHAR(128),
    error_code VARCHAR(128),
    error_message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT uk_dingtalk_export_document_job_dentry UNIQUE (job_id, dentry_uuid)
);

CREATE INDEX idx_dingtalk_export_document_job_id ON dingtalk_export_document (job_id);
CREATE INDEX idx_dingtalk_export_document_status ON dingtalk_export_document (status);
