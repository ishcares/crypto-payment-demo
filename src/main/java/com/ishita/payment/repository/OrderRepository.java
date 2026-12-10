package com.ishita.payment.repository;

import com.ishita.payment.entity.Order;
import com.ishita.payment.enums.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    /**
     * Loads an order AND locks its row until the current transaction ends
     * (PostgreSQL: SELECT ... FOR UPDATE).
     *
     * A second request that tries to lock the same order waits here until the first request's
     * transaction finishes. Requests for OTHER orders are not affected.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    List<Order> findByStatusAndCreatedAtAfter(OrderStatus status, Instant since);
}
