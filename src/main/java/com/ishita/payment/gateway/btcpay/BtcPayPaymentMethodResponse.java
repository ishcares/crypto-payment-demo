package com.ishita.payment.gateway.btcpay;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * One entry of BTCPay's "invoice payment methods" answer
 * (GET /api/v1/invoices/{invoiceId}/payment-methods), with only the fields we use.
 *
 * An invoice can be payable in several ways (on-chain BTC, Lightning ...); each entry lists the
 * payments made that way. By default BTCPay leaves out payments that will never count
 * (replaced or double-spent), so we only see payments that can really count.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record BtcPayPaymentMethodResponse(String paymentMethodId, List<Payment> payments) {

    /**
     * @param receivedDate Unix timestamp in SECONDS: when BTCPay first saw the payment
     * @param status       Invalid, Processing or Settled
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payment(String id, Long receivedDate, String value, String status) {
    }
}
