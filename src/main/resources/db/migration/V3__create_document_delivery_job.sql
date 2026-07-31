CREATE TABLE document_delivery_job (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    delivery_id VARCHAR(64) NOT NULL UNIQUE,
    source_type VARCHAR(64) NOT NULL,
    source_path VARCHAR(1024) NOT NULL,
    include_subfolders BOOLEAN NOT NULL DEFAULT TRUE,
    refresh_policy VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    export_job_id VARCHAR(64),
    package_path VARCHAR(1024),
    package_size_bytes BIGINT,
    total_docs INT NOT NULL DEFAULT 0,
    exported_docs INT NOT NULL DEFAULT 0,
    failed_docs INT NOT NULL DEFAULT 0,
    message VARCHAR(1024),
    error_code VARCHAR(128),
    error_message VARCHAR(1024),
    started_at DATETIME,
    finished_at DATETIME,
    expires_at DATETIME,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL
);

CREATE INDEX idx_document_delivery_status ON document_delivery_job (status);
CREATE INDEX idx_document_delivery_created_at ON document_delivery_job (created_at);
CREATE INDEX idx_document_delivery_export_job ON document_delivery_job (export_job_id);
