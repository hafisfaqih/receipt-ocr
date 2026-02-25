CREATE TABLE receipts (
    id UUID PRIMARY KEY,
    status VARCHAR(50) NOT NULL,
    merchant_name VARCHAR(255),
    date DATE,
    currency VARCHAR(10),
    subtotal NUMERIC(18,2),
    tax NUMERIC(18,2),
    service NUMERIC(18,2),
    discount_total NUMERIC(18,2),
    other_fees NUMERIC(18,2),
    total NUMERIC(18,2),
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE receipt_items (
    id UUID PRIMARY KEY,
    receipt_id UUID NOT NULL REFERENCES receipts(id) ON DELETE CASCADE,
    parent_item_id UUID REFERENCES receipt_items(id) ON DELETE CASCADE,
    kind VARCHAR(50) NOT NULL,
    adjustment_type VARCHAR(50),
    name VARCHAR(255),
    quantity NUMERIC(18,2),
    unit_price NUMERIC(18,2),
    price NUMERIC(18,2),
    amount NUMERIC(18,2),
    sort_order INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_receipt_items_receipt_id ON receipt_items(receipt_id);
CREATE INDEX idx_receipt_items_parent_item_id ON receipt_items(parent_item_id);
CREATE INDEX idx_receipts_status ON receipts(status);
