-- V2: payment_invoices table (one order -> many invoices).
--
-- "One to many" in a database = the MANY side holds a column pointing at the ONE side.
-- Each invoice row stores its order's id in order_id; the orders table doesn't change at all.

CREATE TABLE payment_invoices (
    id                   UUID          PRIMARY KEY,

    -- Foreign key: every invoice must belong to an existing order.
    -- ON DELETE RESTRICT: the database refuses to delete an order that has invoices,
    -- so payment history can never disappear by accident.
    order_id             UUID          NOT NULL REFERENCES orders (id) ON DELETE RESTRICT,

    provider             VARCHAR(30)   NOT NULL,   -- which gateway, e.g. 'BTCPAY'
    provider_invoice_id  VARCHAR(100)  NOT NULL,   -- the gateway's own id for this invoice
    checkout_link        VARCHAR(1000) NOT NULL,   -- where the customer pays

    -- What was actually invoiced. Copied from the order at creation time, so the record stays
    -- correct even if someone later changes the order.
    amount               NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    currency             VARCHAR(3)    NOT NULL,

    status               VARCHAR(20)   NOT NULL
                         CHECK (status IN ('NEW', 'PROCESSING', 'SETTLED', 'EXPIRED', 'INVALID')),
    expires_at           TIMESTAMPTZ   NOT NULL,

    version              BIGINT        NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ   NOT NULL,
    updated_at           TIMESTAMPTZ   NOT NULL,

    -- A webhook says "invoice X of provider P changed". This guarantees X matches exactly one row,
    -- and makes that lookup fast.
    CONSTRAINT uq_payment_invoices_provider_invoice UNIQUE (provider, provider_invoice_id)
);

-- "Show me all invoices of this order" (used to find the newest invoice). Postgres does NOT
-- create an index for a foreign key automatically.
CREATE INDEX idx_payment_invoices_order_id ON payment_invoices (order_id);
