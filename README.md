# crypto-payment-demo

A backend that lets an online shop accept **Bitcoin payments** through a self-hosted
[BTCPay Server](https://btcpayserver.org), and a **read-only reconciliation agent** that
compares the shop's records with BTCPay's and explains every mismatch in plain English.

It is tested end-to-end against a **real BTCPay Server on a private Bitcoin test network
(regtest)**, so real payments, confirmations and webhooks happen, with coins that are worth nothing.

**Stack:** Java 21+, Spring Boot 4, PostgreSQL 17 (Flyway migrations), BTCPay Server 2.4
(Greenfield API), Docker, Testcontainers, WireMock, Ollama (optional local AI).

![Demo: a customer orders, pays in Bitcoin on regtest, BTCPay sends a signed webhook, the order is marked paid once, and the reconciliation report explains what doesn't add up](assets/demo.svg)

*A real run of `scripts/demo.ps1` against BTCPay Server on regtest (IDs, amounts and log lines are from that run).*

---

## What it does

1. **A customer places an order** in USD, EUR, GBP or INR.
2. **They click Pay.** The app asks BTCPay for an invoice. BTCPay converts the price to BTC
   and shows the customer a payment page.
3. **The customer pays.** When the payment confirms, BTCPay sends a signed webhook.
4. **The app checks the webhook, asks BTCPay for the truth, and marks the order PAID** —
   exactly once, even if the same webhook arrives many times.
5. **The reconciliation report** (`GET /api/reconciliation/report`) looks for anything that
   doesn't add up and tells the shop owner what to look at.

```mermaid
sequenceDiagram
    participant C as Customer
    participant A as This app
    participant B as BTCPay Server
    participant N as Bitcoin (regtest)
    C->>A: POST /api/orders
    C->>A: POST /api/orders/{id}/payment
    A->>B: create invoice
    B-->>C: payment page (address + BTC amount)
    C->>N: send BTC, block confirms it
    B->>A: signed webhook
    A->>A: verify signature, skip if already handled
    A->>B: what is this invoice's real state?
    A->>A: mark order PAID (or record a refund needed)
```

## Design decisions

**A webhook is a hint, not the truth.**
The app first checks the webhook's HMAC-SHA256 signature (constant-time compare, before
parsing any JSON). Even a correctly signed message is not trusted on its own: the app then
**asks BTCPay directly** for the invoice's current state and acts on that answer.

**Money is never counted twice.**
BTCPay retries webhooks, and the same event can arrive several times. Each event's id is
saved, and a database unique constraint makes a second copy a no-op. The order row is locked
while an event is handled, so two copies arriving at the same moment can't both win.

**Late payments are handled, not ignored.**
Bitcoin payments can confirm after an invoice expires. BTCPay then reports the invoice as
*Expired + PaidLate*. The app accepts a late payment only if it is confirmed and arrived
within a configurable window (default 1 hour). Anything outside the rules — paid too late,
paid twice, overpaid, underpaid, or paid for an order that can no longer be paid — is
recorded as **"refund needed"** for a person to handle. **The app never sends money itself.**

**Failing safely.**
- No webhook secret configured → every webhook is rejected. Never accept unsigned messages.
- Database or BTCPay down → the webhook answers `503`, so BTCPay retries later instead of the
  event being lost.
- The app's BTCPay API key can **only create and read this store's invoices**: it cannot
  move funds or change the store.
- Secrets come only from environment variables; nothing secret is in the repository.

## The reconciliation agent

`GET /api/reconciliation/report` is **read-only**: it never changes an order, invoice or
refund, and never moves money. It reads our records in one short read-only transaction,
then asks BTCPay about each invoice and lists anything that doesn't match.

| Check | Severity | What it means |
|---|---|---|
| Paid without proof | CRITICAL | An order is PAID, but BTCPay shows no confirmed full payment for it. |
| Missed payment | HIGH | BTCPay has confirmed money the app never recorded (e.g. a lost webhook). |
| Old open refund | MEDIUM | A refund has been waiting longer than a set time (default 3 days). |
| Abandoned order | LOW | An order is still PENDING, no money arrived on any invoice, and its last invoice expired more than 75 minutes ago (the 1-hour late-payment window plus a buffer). |

If BTCPay can't answer for an invoice, the report lists it under **`notChecked`**. The
report is only `allClear` when there are no findings **and** nothing was left unchecked —
a gap is never shown as "everything is fine".

**Code finds, AI explains.** Every finding is produced by plain code, with exact facts.
A local model (via [Ollama](https://ollama.com), off by default) then adds a short
explanation and a suggested next step. The AI never decides anything, and:
- it only sees values produced by the code, never text a customer typed;
- its answer must be short JSON in a fixed shape, or it is thrown away;
- if Ollama is off, slow or wrong, a fixed explanation written in code is used instead;
- every explanation says who wrote it (`"writtenBy": "ai:ollama/llama3.2:3b"` or `"template"`).

Example finding (shortened):

```json
{
  "type": "ABANDONED_ORDER",
  "severity": "LOW",
  "summary": "Order is PENDING with no payment; its last invoice expired 18 minute(s) ago. The customer probably gave up.",
  "facts": { "ourOrderStatus": "PENDING", "invoiceCount": "1", "minutesSinceLastExpiry": "18" },
  "explanation": {
    "text": "This order is still pending, but the last invoice has expired, suggesting the customer abandoned the transaction...",
    "nextStep": "...",
    "writtenBy": "ai:ollama/llama3.2:3b"
  }
}
```

## API

| Method | Path | What it does |
|---|---|---|
| POST | `/api/orders` | Create an order (`productName`, `amount`, `currency`) |
| GET | `/api/orders/{id}` | Read an order |
| POST | `/api/orders/{id}/payment` | Get a BTCPay invoice for the order (reuses an unpaid one if it still has time left) |
| POST | `/api/webhooks/payments` | Receives BTCPay webhooks |
| GET | `/api/reconciliation/report?explain=true` | The reconciliation report |

Interactive docs: http://localhost:8090/swagger-ui.html while the app runs.

## Run it locally

Needs Docker and Java 21+. The scripts are PowerShell.

```powershell
# 1. The app's database
docker compose up -d

# 2. A real BTCPay Server on regtest (bitcoind, NBXplorer, BTCPay), then set it up once
docker compose -f docker-compose.btcpay.yml up -d
.\scripts\btcpay-setup.ps1          # creates store, wallet, webhook and a limited API key

# 3. Start the app with those settings
. .\.btcpay-regtest.local.ps1       # written by the setup script, ignored by git
.\mvnw.cmd spring-boot:run

# 4. In another terminal: order -> invoice -> payment -> webhook -> PAID
.\scripts\demo.ps1
Invoke-RestMethod http://localhost:8090/api/reconciliation/report | ConvertTo-Json -Depth 6
```

Optional AI explanations: install [Ollama](https://ollama.com), run `ollama pull llama3.2:3b`,
and set `$env:OLLAMA_ENABLED = "true"` before starting the app.

`scripts/regtest-pay.ps1` can also pay an invoice without confirming it, pay a different
amount, or just mine a block — useful for trying the late, partial and duplicate cases by hand.

## Tests

```powershell
.\mvnw.cmd test      # needs Docker
```

**214 tests.** Integration tests run against a real PostgreSQL (Testcontainers) with a fake
BTCPay and a fake Ollama (WireMock), covering signatures, duplicate and out-of-order webhooks,
late, partial, double and over-payments, BTCPay being down or slow, every reconciliation
check, and the AI giving slow, broken or oversized answers.

## Known limits and next steps

- **The reconciliation report has no login yet.** It must be limited to the store owner before
  this runs anywhere public.
- **Regtest only so far.** Running on testnet or mainnet needs a hosted BTCPay and HTTPS.
- **The small local model is not always right.** In live testing it sometimes suggested a
  next step that didn't fit the finding — which is exactly why it only explains and never decides.
- **No front end yet.** A shop page and an admin page for the report are next.
