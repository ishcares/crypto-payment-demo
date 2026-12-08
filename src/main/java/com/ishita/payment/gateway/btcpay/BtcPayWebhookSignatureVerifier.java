package com.ishita.payment.gateway.btcpay;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Checks that a webhook really comes from BTCPay Server.
 *
 * BTCPay signs every webhook with a secret that only BTCPay and our app know:
 * header "BTCPay-Sig" = "sha256=" + hex( HMAC-SHA256(key = webhook secret, data = raw body bytes) ).
 * We compute the same value and compare. Anyone can call our webhook URL, but without the
 * secret nobody can produce a matching signature for a body they made up or edited.
 *
 * Rules this class follows:
 * - It checks the RAW bytes, before anyone reads the JSON. Reading JSON into objects and writing
 *   it back can change spacing or field order, which would break a genuine signature.
 * - It compares with MessageDigest.isEqual, which takes the same time whether the first byte or
 *   the last byte is wrong. A normal equals() stops at the first difference, and by timing many
 *   requests an attacker could guess the signature byte by byte (a "timing attack").
 * - No secret configured means every webhook is rejected ("fail closed"). A setup mistake must
 *   never let unsigned messages through.
 * - Bad input never throws: it answers false, so the caller simply turns false into 401.
 *   It only throws if the Java runtime itself is broken (no HMAC-SHA256), which is our fault.
 *
 * A valid signature proves WHO sent the message. It does not prove the payment is final: the
 * caller still asks BTCPay for the invoice before changing any order.
 */
public class BtcPayWebhookSignatureVerifier {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String PREFIX = "sha256=";

    /** Null when no secret is configured; then everything is rejected. */
    private final SecretKeySpec key;

    public BtcPayWebhookSignatureVerifier(String webhookSecret) {
        this.key = (webhookSecret == null || webhookSecret.isBlank())
                ? null
                : new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /**
     * @param rawBody         the request body exactly as received, byte for byte
     * @param signatureHeader the value of the "BTCPay-Sig" header (may be null if it was missing)
     * @return true only if the header is a correct signature of this exact body
     */
    public boolean isValid(byte[] rawBody, String signatureHeader) {
        if (key == null || rawBody == null || signatureHeader == null || !signatureHeader.startsWith(PREFIX)) {
            return false;
        }

        byte[] received;
        try {
            // Accepts upper- and lower-case hex; rejects anything that isn't hex.
            received = HexFormat.of().parseHex(signatureHeader.substring(PREFIX.length()));
        } catch (IllegalArgumentException notHex) {
            return false;
        }

        return MessageDigest.isEqual(expectedSignature(rawBody), received);
    }

    private byte[] expectedSignature(byte[] rawBody) {
        try {
            // A Mac object is not thread-safe, so each call makes its own. Webhooks are rare,
            // so the small cost doesn't matter.
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(rawBody);
        } catch (GeneralSecurityException e) {
            // HmacSHA256 is built into every Java runtime, so this means a broken installation.
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
