package com.ishita.payment.repository;

import com.ishita.payment.entity.Refund;
import com.ishita.payment.enums.RefundStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    /** The store owner's to-do list, oldest first. */
    List<Refund> findByStatusOrderByCreatedAtAsc(RefundStatus status);

    /** Every refund case of one order. */
    List<Refund> findByOrder_IdOrderByCreatedAtAsc(UUID orderId);
}
