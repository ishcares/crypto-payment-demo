package com.ishita.payment.repository;

import com.ishita.payment.entity.PaymentInvoice;
import org.springframework.data.jpa.repository.JpaRepository;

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

    /** All invoices of one order, newest first. */
    List<PaymentInvoice> findByOrder_IdOrderByCreatedAtDesc(UUID orderId);

    /** Only the newest invoice of an order (PaymentService decides whether it can be reused). */
    Optional<PaymentInvoice> findFirstByOrder_IdOrderByCreatedAtDesc(UUID orderId);
}
