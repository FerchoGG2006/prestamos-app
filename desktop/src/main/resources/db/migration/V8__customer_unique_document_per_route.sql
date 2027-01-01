PRAGMA foreign_keys = OFF;

CREATE TABLE customer_new (
    id TEXT PRIMARY KEY,
    full_name TEXT NOT NULL,
    document_number TEXT NOT NULL,
    phone TEXT NOT NULL,
    alt_phone TEXT,
    address TEXT,
    neighborhood TEXT,
    city TEXT,
    occupation TEXT,
    business_name TEXT,
    notes TEXT,
    status TEXT NOT NULL,
    route_id TEXT REFERENCES route(id),
    collector_id TEXT REFERENCES app_user(id),
    created_at TEXT NOT NULL,
    order_index INTEGER DEFAULT 0,
    habeas_data_accepted_at TEXT,
    habeas_data_policy_version TEXT,
    habeas_data_evidence TEXT,
    is_anonymized INTEGER NOT NULL DEFAULT 0,
    anonymized_at TEXT
);

INSERT INTO customer_new (
    id, full_name, document_number, phone, alt_phone, address, neighborhood, city,
    occupation, business_name, notes, status, route_id, collector_id, created_at,
    order_index, habeas_data_accepted_at, habeas_data_policy_version,
    habeas_data_evidence, is_anonymized, anonymized_at
)
SELECT
    id, full_name, document_number, phone, alt_phone, address, neighborhood, city,
    occupation, business_name, notes, status, route_id, collector_id, created_at,
    COALESCE(order_index, 0), habeas_data_accepted_at, habeas_data_policy_version,
    habeas_data_evidence, COALESCE(is_anonymized, 0), anonymized_at
FROM customer;

DROP TABLE customer;
ALTER TABLE customer_new RENAME TO customer;

CREATE UNIQUE INDEX IF NOT EXISTS uq_customer_route_document
    ON customer (COALESCE(route_id, ''), document_number);

CREATE INDEX IF NOT EXISTS idx_customer_document_number
    ON customer (document_number);

PRAGMA foreign_keys = ON;
