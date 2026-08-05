CREATE TABLE document_delivery_client (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    client_id VARCHAR(64) NOT NULL UNIQUE,
    client_name VARCHAR(128) NOT NULL,
    api_key_hash CHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    allowed_path_prefix VARCHAR(1024),
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL
);

ALTER TABLE document_delivery_job
    ADD COLUMN client_id VARCHAR(64) NOT NULL DEFAULT 'legacy';

ALTER TABLE document_delivery_job
    ALTER COLUMN client_id DROP DEFAULT;

CREATE INDEX idx_document_delivery_client_delivery
    ON document_delivery_job (client_id, delivery_id);
