-- V4: refunds table, plus a "payment handled" marker on invoices.
--
-- Our rule: never deliver without confirmed money, and never quietly keep money we shouldn't.
-- Every payment we can't deliver for (too late, paid twice, paid too much or too little) gets a
-- row here: a to-do list for the store owner. Our app never sends money itself; a person makes
-- the refund in BTCPay and then marks the row DONE.

CREATE TABLE refunds (
    id                  UUID         PRIMARY KEY,
    order_id            UUID         NOT NULL REFERENCES orders (id) ON DELETE RESTRICT,
    payment_invoice_id  UUID         NOT NULL REFERENCES payment_invoices (id) ON DELETE RESTRICT,

    reason              VARCHAR(30)  NOT NULL
                        CHECK (reason IN ('LATE_AFTER_WINDOW', 'PAID_TWICE', 'OVERPAID', 'UNDERPAID',
                                          'ORDER_NOT_PAYABLE')),
    status              VARCHAR(10)  NOT NULL CHECK (status IN ('OPEN', 'DONE')),

    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL,
    updated_at          TIMESTAMPTZ  NOT NULL,

    -- One refund case per invoice and reason, even if the same news reaches us twice.
    CONSTRAINT uq_refunds_invoice_reason UNIQUE (payment_invoice_id, reason)
);

CREATE INDEX idx_refunds_order_id ON refunds (order_id);
CREATE INDEX idx_refunds_open ON refunds (status) WHERE status = 'OPEN';

-- TRUE once this invoice's money has been dealt with: either it paid the order, or it was
-- recorded as a refund. Stops the same money being counted twice when several different events
-- about one invoice arrive (for a late payment the provider keeps the invoice EXPIRED, so its
-- status alone can't tell us).
ALTER TABLE payment_invoices ADD COLUMN payment_handled BOOLEAN NOT NULL DEFAULT FALSE;
