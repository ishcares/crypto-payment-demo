package com.ishita.payment.entity;

import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One invoice created at a payment gateway for one order. One order can have many invoices
 * (e.g. the first one expired and the customer tried again); every invoice is kept.
 *
 * The relationship is mapped from THIS side only (@ManyToOne: many invoices -> one order).
 * Order has no List<PaymentInvoice> field on purpose:
 *  - simpler: no two-sided relationship to keep in sync;
 *  - safer: loading an Order never accidentally loads its whole invoice history.
 * To get an order's invoices we ask PaymentInvoiceRepository.
 */
@Entity
@Table(name = "payment_invoices")
public class PaymentInvoice {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // LAZY: the Order is only loaded from the database if code actually calls getOrder().
    // optional = false: an invoice without an order is impossible (also NOT NULL in the SQL).
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @Column(nullable = false, length = 30, updatable = false)
    private String provider;

    @Column(name = "provider_invoice_id", nullable = false, length = 100, updatable = false)
    private String providerInvoiceId;

    @Column(name = "checkout_link", nullable = false, length = 1000)
    private String checkoutLink;

    // Snapshot of what was invoiced, copied from the order when the invoice was created.
    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GatewayInvoiceStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /**
     * True once this invoice's money has been dealt with: it paid the order, or it was recorded
     * as a refund. Several different events can arrive about one invoice; this stops the same
     * money from being counted twice.
     */
    @Column(name = "payment_handled", nullable = false)
    private boolean paymentHandled;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentInvoice() {
        // for JPA
    }

    private PaymentInvoice(Order order, String provider, GatewayInvoice invoice) {
        this.order = Objects.requireNonNull(order, "order");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.providerInvoiceId = Objects.requireNonNull(invoice.invoiceId(), "invoiceId");
        this.checkoutLink = Objects.requireNonNull(invoice.checkoutLink(), "checkoutLink");
        this.status = Objects.requireNonNull(invoice.status(), "status");
        this.expiresAt = Objects.requireNonNull(invoice.expiresAt(), "expiresAt");
        this.amount = order.getAmount();
        this.currency = order.getCurrency();
    }

    /** Record an invoice the gateway just created for this order. */
    public static PaymentInvoice create(Order order, String provider, GatewayInvoice invoice) {
        return new PaymentInvoice(order, provider, invoice);
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    // ---- Changes, only from verified payment webhooks -----------------------------------------

    /** Copy the provider's current status (asked from the provider, never taken from a webhook). */
    public void recordProviderStatus(GatewayInvoiceStatus providerStatus) {
        this.status = Objects.requireNonNull(providerStatus, "providerStatus");
    }

    /** This invoice's money has now been dealt with (delivered or recorded for refund). */
    public void markPaymentHandled() {
        this.paymentHandled = true;
    }

    public boolean isPaymentHandled() {
        return paymentHandled;
    }


    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public String getProvider() {
        return provider;
    }

    public String getProviderInvoiceId() {
        return providerInvoiceId;
    }

    public String getCheckoutLink() {
        return checkoutLink;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public GatewayInvoiceStatus getStatus() {
        return status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
