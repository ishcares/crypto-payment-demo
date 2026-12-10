package com.ishita.payment.repository;

import com.ishita.payment.entity.PaymentInvoice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data writes the SQL for these methods from their NAMES:
 *  findByProviderAndProviderInvoiceId  -> WHERE provider = ? AND provider_invoice_id = ?
 *  findByOrder_IdOrderByCreatedAtDesc  -> WHERE order_id = ? ORDER BY created_at DESC
 * ("Order_Id" = the id of the 'order' field; the underscore makes that path explicit.)
 */
public interface PaymentInvoiceRepository extends JpaRepository<PaymentInvoice, UUID> {

    /** A webhook names an invoice; find our row for it. */
    Optional<PaymentInvoice> findByProviderAndProviderInvoiceId(String provider, String providerInvoiceId);

    /** Every invoice created after the given time, with its order loaded in the same query. */
    @EntityGraph(attributePaths = "order")
    List<PaymentInvoice> findByCreatedAtAfter(Instant since);

    /** All invoices of one order, newest first. */
    List<PaymentInvoice> findByOrder_IdOrderByCreatedAtDesc(UUID orderId);

    /** Only the newest invoice of an order (PaymentService decides whether it can be reused). */
    Optional<PaymentInvoice> findFirstByOrder_IdOrderByCreatedAtDesc(UUID orderId);

    /**
     * Only the order id of an invoice, without loading the invoice itself. The webhook uses it to
     * lock the order FIRST and only then read the invoice, so it always sees fresh data.
     */
    @Query("select i.order.id from PaymentInvoice i where i.provider = :provider and i.providerInvoiceId = :invoiceId")
    Optional<UUID> findOrderIdByProviderInvoice(@Param("provider") String provider,
                                                @Param("invoiceId") String providerInvoiceId);
}
