package com.ishita.payment.gateway.btcpay;

/**
 * JSON body for BTCPay's "create invoice" call: POST /api/v1/stores/{storeId}/invoices.
 * Field names must match BTCPay's API exactly (checked against its OpenAPI spec).
 *
 * @param amount   a STRING, e.g. "49.99": BTCPay's API sends decimals as text, so no
 *                 precision is lost in floating point
 * @param currency e.g. "USD"; BTCPay converts it to BTC using its exchange rate
 * @param metadata orderId lets anyone looking at the invoice in BTCPay find our order
 * @param checkout how long the customer has to pay
 */
record BtcPayCreateInvoiceRequest(String amount, String currency, Metadata metadata, Checkout checkout) {

    record Metadata(String orderId, String itemDesc) {
    }

    record Checkout(int expirationMinutes) {
    }
}
