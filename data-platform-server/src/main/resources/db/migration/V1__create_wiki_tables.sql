CREATE TABLE wiki_document (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    dingtalk_node_id VARCHAR(128) NOT NULL,
    title VARCHAR(512) NOT NULL,
    workspace_name VARCHAR(255) NOT NULL,
    dingtalk_path JSON NOT NULL,
    sync_status VARCHAR(32) NOT NULL,
    source_updated_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wiki_document_dingtalk_node_id (dingtalk_node_id),
    KEY idx_wiki_document_workspace (workspace_name),
    KEY idx_wiki_document_updated_at (updated_at)
);

CREATE TABLE wiki_document_file (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    document_id BIGINT NOT NULL,
    docx_path VARCHAR(1024) NULL,
    markdown_path VARCHAR(1024) NOT NULL,
    assets_path VARCHAR(1024) NULL,
    file_hash VARCHAR(128) NULL,
    convert_status VARCHAR(32) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wiki_document_file_document_id (document_id),
    CONSTRAINT fk_wiki_document_file_document
        FOREIGN KEY (document_id) REFERENCES wiki_document (id)
        ON DELETE CASCADE
);

CREATE TABLE wiki_tag (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(128) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wiki_tag_name (name)
);

CREATE TABLE wiki_document_tag (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    document_id BIGINT NOT NULL,
    tag_id BIGINT NOT NULL,
    source VARCHAR(16) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wiki_document_tag_document_tag_source (document_id, tag_id, source),
    KEY idx_wiki_document_tag_tag_source (tag_id, source),
    CONSTRAINT fk_wiki_document_tag_document
        FOREIGN KEY (document_id) REFERENCES wiki_document (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_wiki_document_tag_tag
        FOREIGN KEY (tag_id) REFERENCES wiki_tag (id)
        ON DELETE CASCADE
);

CREATE TABLE wiki_sync_job (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_id VARCHAR(64) NOT NULL,
    trigger_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    operator_id VARCHAR(128) NOT NULL,
    workspace_name VARCHAR(255) NOT NULL,
    folder_path JSON NULL,
    include_subfolders TINYINT(1) NOT NULL DEFAULT 1,
    total_docs INT NOT NULL DEFAULT 0,
    exported_docs INT NOT NULL DEFAULT 0,
    failed_docs INT NOT NULL DEFAULT 0,
    started_at DATETIME NULL,
    finished_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_wiki_sync_job_job_id (job_id),
    KEY idx_wiki_sync_job_status (status),
    KEY idx_wiki_sync_job_created_at (created_at)
);

CREATE TABLE wiki_sync_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    job_id VARCHAR(64) NOT NULL,
    document_id BIGINT NULL,
    level VARCHAR(16) NOT NULL,
    error_code VARCHAR(64) NULL,
    message VARCHAR(2000) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_wiki_sync_log_job_id (job_id),
    KEY idx_wiki_sync_log_document_id (document_id),
    CONSTRAINT fk_wiki_sync_log_document
        FOREIGN KEY (document_id) REFERENCES wiki_document (id)
        ON DELETE SET NULL
);
