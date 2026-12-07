package com.ishita.payment.entity;

import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.exception.InvalidStatusTransitionException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// "order" is a reserved word in SQL, so the table is "orders".
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    // Optimistic locking: if two webhooks load the same order and both try to save,
    // the second save fails instead of silently overwriting the first.
    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** JPA needs a no-arg constructor; protected so application code can't build an empty order. */
    protected Order() {
    }

    /** A new order always starts PENDING: no caller can create one in any other state. */
    public Order(String productName, BigDecimal amount, String currency) {
        this.productName = productName;
        this.amount = amount;
        this.currency = currency;
        this.status = OrderStatus.PENDING;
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

    // ---- State transitions -------------------------------------------------------------
    // There is deliberately no public setStatus(): every change goes through the state machine.

    /** @return true if the status changed, false if the order was already PAID (duplicate event). */
    public boolean markPaid() {
        return transitionTo(OrderStatus.PAID);
    }

    /** @return true if the status changed, false if the order was already EXPIRED. */
    public boolean markExpired() {
        return transitionTo(OrderStatus.EXPIRED);
    }

    /** @return true if the status changed, false if the order was already FAILED. */
    public boolean markFailed() {
        return transitionTo(OrderStatus.FAILED);
    }

    /**
     * Moving to the status the order already has is a harmless no-op (returns false), because
     * gateways re-send webhooks. Any other move the state machine forbids throws.
     */
    private boolean transitionTo(OrderStatus target) {
        if (status == target) {
            return false;
        }
        if (!status.canTransitionTo(target)) {
            throw new InvalidStatusTransitionException(id, status, target);
        }
        status = target;
        return true;
    }

    // ---- Getters ------------------------------------------------------------------------

    public UUID getId() {
        return id;
    }

    public String getProductName() {
        return productName;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public OrderStatus getStatus() {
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
