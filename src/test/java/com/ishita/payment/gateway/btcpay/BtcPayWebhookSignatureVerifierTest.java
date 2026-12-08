package com.ishita.payment.gateway.btcpay;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plain unit tests: no Spring, no network.
 *
 * BTCPay signs every webhook like this:
 *   header "BTCPay-Sig" = "sha256=" + hex( HMAC-SHA256(key = webhook secret, data = raw body bytes) )
 *
 * Only BTCPay and our app know the secret, so only they can make a matching signature.
 * Anyone else can call our webhook URL, but they can't sign the message.
 */
class BtcPayWebhookSignatureVerifierTest {

    private static final String SECRET = "test-webhook-secret";

    private static final byte[] BODY =
            "{\"deliveryId\":\"AbC123\",\"type\":\"InvoiceSettled\",\"invoiceId\":\"INV-77\"}"
                    .getBytes(StandardCharsets.UTF_8);

    private final BtcPayWebhookSignatureVerifier verifier = new BtcPayWebhookSignatureVerifier(SECRET);

    /** Signs a body the same way BTCPay does, so tests can build valid and invalid cases. */
    private static String sign(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Nested
    class GenuineMessages {

        @Test
        void acceptsACorrectSignature() {
            assertTrue(verifier.isValid(BODY, sign(BODY, SECRET)));
        }

        @Test
        void matchesAValueComputedOutsideJava() {
            // Computed separately with Python's hmac module. Proves our formula matches the standard,
            // not just that our test helper agrees with our own code.
            String expected = "sha256=9dbb73b5f3d5be588beb740a5c561c8e49e208f79ea745482b16bf008d5cf398";
            assertTrue(verifier.isValid(BODY, expected));
        }

        @Test
        void acceptsUppercaseHex() {
            // Same bytes, different spelling: the signature is still correct.
            String upper = "sha256=" + sign(BODY, SECRET).substring("sha256=".length()).toUpperCase();
            assertTrue(verifier.isValid(BODY, upper));
        }

        @Test
        void signsTheRawBytesIncludingNonAsciiCharacters() {
            byte[] body = "{\"note\":\"café ₹100\"}".getBytes(StandardCharsets.UTF_8);
            assertTrue(verifier.isValid(body, sign(body, SECRET)));
        }
    }

    @Nested
    class TamperedMessages {

        @Test
        void rejectsABodyWithOneCharacterChanged() {
            // An attacker copies a real signature and edits the invoice id.
            byte[] edited = new String(BODY, StandardCharsets.UTF_8)
                    .replace("INV-77", "INV-78")
                    .getBytes(StandardCharsets.UTF_8);
            assertFalse(verifier.isValid(edited, sign(BODY, SECRET)));
        }

        @Test
        void rejectsTheSameJsonWrittenDifferently() {
            // Same meaning, one extra space. This is why we check the raw bytes BEFORE reading the JSON:
            // turning JSON into objects and back can change spacing and break a genuine signature.
            byte[] reformatted = "{\"deliveryId\": \"AbC123\",\"type\":\"InvoiceSettled\",\"invoiceId\":\"INV-77\"}"
                    .getBytes(StandardCharsets.UTF_8);
            assertFalse(verifier.isValid(reformatted, sign(BODY, SECRET)));
        }

        @Test
        void rejectsASignatureMadeWithAnotherSecret() {
            assertFalse(verifier.isValid(BODY, sign(BODY, "attacker-guess")));
        }
    }

    @Nested
    class BrokenHeaders {

        @Test
        void rejectsAMissingHeader() {
            assertFalse(verifier.isValid(BODY, null));
        }

        @Test
        void rejectsAnEmptyHeader() {
            assertFalse(verifier.isValid(BODY, ""));
        }

        @Test
        void rejectsAHeaderWithoutTheSha256Prefix() {
            String withoutPrefix = sign(BODY, SECRET).substring("sha256=".length());
            assertFalse(verifier.isValid(BODY, withoutPrefix));
        }

        @Test
        void rejectsAHeaderThatIsNotHex() {
            assertFalse(verifier.isValid(BODY, "sha256=not-a-hex-value"));
        }

        @Test
        void rejectsAShortenedSignature() {
            String shortened = sign(BODY, SECRET).substring(0, 20);
            assertFalse(verifier.isValid(BODY, shortened));
        }

        @Test
        void rejectsAMissingBody() {
            assertFalse(verifier.isValid(null, sign(BODY, SECRET)));
        }
    }

    @Nested
    class MissingSecret {

        // If the webhook secret isn't set on the server, we must reject everything ("fail closed"),
        // never accept everything. A server with no secret must not process payments.

        @Test
        void rejectsEverythingWhenTheSecretIsEmpty() {
            BtcPayWebhookSignatureVerifier noSecret = new BtcPayWebhookSignatureVerifier("");
            assertFalse(noSecret.isValid(BODY, sign(BODY, "some-key")));
        }

        @Test
        void rejectsEverythingWhenTheSecretIsMissing() {
            BtcPayWebhookSignatureVerifier noSecret = new BtcPayWebhookSignatureVerifier(null);
            assertFalse(noSecret.isValid(BODY, sign(BODY, "some-key")));
        }
    }
}
