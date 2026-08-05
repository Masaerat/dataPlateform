CREATE TABLE document_delivery_client_path (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    client_id VARCHAR(64) NOT NULL,
    allowed_path_prefix VARCHAR(1024) NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT fk_document_delivery_client_path_client
        FOREIGN KEY (client_id) REFERENCES document_delivery_client (client_id)
        ON UPDATE CASCADE ON DELETE CASCADE
);

CREATE INDEX idx_document_delivery_client_path_client
    ON document_delivery_client_path (client_id);

INSERT INTO document_delivery_client_path (
    client_id, allowed_path_prefix, created_at, updated_at
)
SELECT client_id, TRIM(allowed_path_prefix), created_at, updated_at
FROM document_delivery_client
WHERE allowed_path_prefix IS NOT NULL
  AND TRIM(allowed_path_prefix) <> '';

ALTER TABLE document_delivery_client
    DROP COLUMN allowed_path_prefix;
