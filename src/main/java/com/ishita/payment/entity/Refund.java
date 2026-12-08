package com.ishita.payment.entity;

import com.ishita.payment.enums.RefundReason;
import com.ishita.payment.enums.RefundStatus;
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

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A payment that must be sent back to the customer: one row per invoice and reason.
 *
 * It holds no amount on purpose: the person doing the refund reads the exact amount (and the
 * customer's refund address) in BTCPay, which knows what really arrived. Our app only records
 * THAT a refund is needed and WHY, and never sends money itself.
 */
@Entity
@Table(name = "refunds")
public class Refund {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_invoice_id", nullable = false, updatable = false)
    private PaymentInvoice invoice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private RefundReason reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RefundStatus status;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Refund() {
        // for JPA
    }

    private Refund(PaymentInvoice invoice, RefundReason reason) {
        this.invoice = Objects.requireNonNull(invoice, "invoice");
        this.order = invoice.getOrder();
        this.reason = Objects.requireNonNull(reason, "reason");
        this.status = RefundStatus.OPEN;
    }

    /** A new refund case always starts OPEN. */
    public static Refund open(PaymentInvoice invoice, RefundReason reason) {
        return new Refund(invoice, reason);
    }

    /** A person has sent the money back. @return false if it was already DONE. */
    public boolean markDone() {
        if (status == RefundStatus.DONE) {
            return false;
        }
        status = RefundStatus.DONE;
        return true;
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

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public PaymentInvoice getInvoice() {
        return invoice;
    }

    public RefundReason getReason() {
        return reason;
    }

    public RefundStatus getStatus() {
        return status;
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
