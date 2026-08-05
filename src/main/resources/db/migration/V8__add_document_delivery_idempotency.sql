ALTER TABLE document_delivery_job
    ADD COLUMN idempotency_key VARCHAR(128) NOT NULL DEFAULT '';

ALTER TABLE document_delivery_job
    ADD COLUMN request_fingerprint CHAR(64) NOT NULL
        DEFAULT '0000000000000000000000000000000000000000000000000000000000000000';

UPDATE document_delivery_job
SET idempotency_key = CONCAT('legacy-', delivery_id)
WHERE idempotency_key = '';

ALTER TABLE document_delivery_job
    ALTER COLUMN idempotency_key DROP DEFAULT;

ALTER TABLE document_delivery_job
    ALTER COLUMN request_fingerprint DROP DEFAULT;

CREATE UNIQUE INDEX uk_delivery_client_idempotency
    ON document_delivery_job (client_id, idempotency_key);
