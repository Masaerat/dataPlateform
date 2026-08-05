INSERT INTO document_delivery_client (
    client_id, client_name, api_key_hash, enabled, created_at, updated_at
)
SELECT
    'legacy',
    '历史文档交付任务',
    '0000000000000000000000000000000000000000000000000000000000000000',
    FALSE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
WHERE NOT EXISTS (
    SELECT 1
    FROM document_delivery_client
    WHERE client_id = 'legacy'
);

ALTER TABLE document_delivery_job
    ADD CONSTRAINT fk_document_delivery_job_client
        FOREIGN KEY (client_id) REFERENCES document_delivery_client (client_id)
        ON UPDATE CASCADE ON DELETE RESTRICT;
