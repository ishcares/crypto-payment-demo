-- V1: orders table.
-- Flyway runs each V<n>__*.sql file once, in order, and records it in flyway_schema_history.
-- Never edit a migration after it has run; add V2, V3 ... instead.

CREATE TABLE orders (
    id            UUID          PRIMARY KEY,
    product_name  VARCHAR(255)  NOT NULL,
    amount        NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    currency      VARCHAR(3)    NOT NULL,
    status        VARCHAR(20)   NOT NULL CHECK (status IN ('PENDING', 'PAID', 'EXPIRED', 'FAILED')),
    version       BIGINT        NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ   NOT NULL,
    updated_at    TIMESTAMPTZ   NOT NULL
);

-- An order-expiry job looks up PENDING orders.
CREATE INDEX idx_orders_status ON orders (status);
