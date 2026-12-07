package com.ishita.payment.gateway.btcpay;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The part of BTCPay's invoice JSON ("InvoiceData") that we use.
 *
 * ignoreUnknown = true: BTCPay returns many more fields, and may add new ones in future
 * versions. We only read what we need, so a BTCPay upgrade can't break us.
 *
 * @param createdTime    Unix timestamp in SECONDS (not milliseconds)
 * @param expirationTime Unix timestamp in SECONDS
 * @param status         New, Processing, Settled, Expired or Invalid
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record BtcPayInvoiceResponse(
        String id,
        String storeId,
        String checkoutLink,
        String status,
        String additionalStatus,
        Long createdTime,
        Long expirationTime,
        String amount,
        String currency) {
}
