ALTER TABLE receipts ADD COLUMN response_data JSONB;
DROP TABLE IF EXISTS receipt_items;
