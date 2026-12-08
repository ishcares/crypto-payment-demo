-- V3: webhook_deliveries table, one row per payment-gateway event we have handled.
--
-- Each row is a receipt: "gateway P told us event E about invoice I, and this is what we did".
-- It has two jobs:
--   1. Never handle the same event twice: gateways resend events when they aren't sure we got
--      them, so the same event can arrive several times.
--   2. A history of everything the gateway told us, to answer "why is this order not paid?"
--
-- No foreign key to payment_invoices on purpose: the receipt records what the GATEWAY said,
-- even about an invoice we can't find, and must never block deleting or changing other data.

CREATE TABLE webhook_deliveries (
    id                   UUID          PRIMARY KEY,

    provider             VARCHAR(30)   NOT NULL,   -- which gateway, e.g. 'BTCPAY'

    -- One id per EVENT. When the gateway resends an event, the resend gets a new delivery id but
    -- points back to the first one; we store that first id here, so all copies share one value.
    event_id             VARCHAR(100)  NOT NULL,

    -- The id of the attempt that actually reached us (kept for tracing in the gateway's logs).
    delivery_id          VARCHAR(100)  NOT NULL,

    provider_invoice_id  VARCHAR(100)  NOT NULL,   -- which invoice the event is about
    event_type           VARCHAR(50)   NOT NULL,   -- e.g. 'InvoiceSettled'
    result               VARCHAR(50)   NOT NULL,   -- what we did, e.g. 'ORDER_PAID'
    received_at          TIMESTAMPTZ   NOT NULL,

    -- The rule that makes duplicates impossible, even if two copies arrive at the same moment.
    -- Per provider, because two gateways could use the same id by coincidence.
    CONSTRAINT uq_webhook_deliveries_provider_event UNIQUE (provider, event_id)
);

-- "Show everything the gateway told us about this invoice."
CREATE INDEX idx_webhook_deliveries_invoice ON webhook_deliveries (provider, provider_invoice_id);
