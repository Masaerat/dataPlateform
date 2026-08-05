UPDATE document_delivery_client
SET client_name = '历史文档交付任务',
    api_key_hash = '0000000000000000000000000000000000000000000000000000000000000000',
    enabled = FALSE,
    updated_at = CURRENT_TIMESTAMP
WHERE client_id = 'legacy';
