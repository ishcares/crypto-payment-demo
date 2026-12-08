package com.ishita.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A receipt for one payment-gateway event we have handled.
 *
 * Saved in the SAME transaction as the change it caused (e.g. the order becoming PAID). If that
 * change fails, the receipt is rolled back too, so the gateway's resend is processed normally.
 *
 * Write-once: every column is updatable = false and there are no setters. A receipt describes
 * what happened; it is never edited afterwards.
 */
@Entity
@Table(name = "webhook_deliveries")
public class WebhookDelivery {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 30, updatable = false)
    private String provider;

    /** Same value for every copy of one event (the first delivery's id). */
    @Column(name = "event_id", nullable = false, length = 100, updatable = false)
    private String eventId;

    /** The attempt that actually reached us. */
    @Column(name = "delivery_id", nullable = false, length = 100, updatable = false)
    private String deliveryId;

    @Column(name = "provider_invoice_id", nullable = false, length = 100, updatable = false)
    private String providerInvoiceId;

    @Column(name = "event_type", nullable = false, length = 50, updatable = false)
    private String eventType;

    /** What we did with the event, e.g. "ORDER_PAID" or "IGNORED". Stored as text. */
    @Column(nullable = false, length = 50, updatable = false)
    private String result;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected WebhookDelivery() {
        // for JPA
    }

    private WebhookDelivery(String provider, String eventId, String deliveryId,
                            String providerInvoiceId, String eventType, String result) {
        this.provider = Objects.requireNonNull(provider, "provider");
        this.eventId = Objects.requireNonNull(eventId, "eventId");
        this.deliveryId = Objects.requireNonNull(deliveryId, "deliveryId");
        this.providerInvoiceId = Objects.requireNonNull(providerInvoiceId, "providerInvoiceId");
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        this.result = Objects.requireNonNull(result, "result");
    }

    /** Record that we handled this event and what we did with it. */
    public static WebhookDelivery record(String provider, String eventId, String deliveryId,
                                         String providerInvoiceId, String eventType, String result) {
        return new WebhookDelivery(provider, eventId, deliveryId, providerInvoiceId, eventType, result);
    }

    @PrePersist
    protected void onCreate() {
        receivedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getProvider() {
        return provider;
    }

    public String getEventId() {
        return eventId;
    }

    public String getDeliveryId() {
        return deliveryId;
    }

    public String getProviderInvoiceId() {
        return providerInvoiceId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getResult() {
        return result;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
