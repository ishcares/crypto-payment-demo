package com.ishita.payment.repository;

import com.ishita.payment.entity.WebhookDelivery;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * Spring Data writes the SQL from the method names:
 *  existsByProviderAndEventId -> SELECT ... WHERE provider = ? AND event_id = ? (true/false)
 *  findByProviderAndProviderInvoiceIdOrderByReceivedAtAsc
 *                             -> WHERE provider = ? AND provider_invoice_id = ? ORDER BY received_at
 */
public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, UUID> {

    /**
     * Quick "have we handled this event already?" check. The UNIQUE constraint is the real
     * guarantee; this check just lets the common case (a plain resend) skip the work politely.
     */
    boolean existsByProviderAndEventId(String provider, String eventId);

    /** Everything the gateway told us about one invoice, oldest first. */
    List<WebhookDelivery> findByProviderAndProviderInvoiceIdOrderByReceivedAtAsc(String provider,
                                                                               String providerInvoiceId);
}
