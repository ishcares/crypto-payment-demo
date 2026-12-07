package com.ishita.payment.entity;

import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.exception.InvalidStatusTransitionException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plain unit tests: no Spring, no database. The state machine is pure Java, so
 * it's cheap to test fully.
 */
class OrderTest {

    private static Order newOrder() {
        return new Order("Test product", new BigDecimal("10.00"), "USD");
    }

    @Test
    void newOrderStartsPending() {
        assertEquals(OrderStatus.PENDING, newOrder().getStatus());
    }

    @Nested
    class FromPending {

        @Test
        void canBePaid() {
            Order order = newOrder();
            assertTrue(order.markPaid());
            assertEquals(OrderStatus.PAID, order.getStatus());
        }

        @Test
        void canExpire() {
            Order order = newOrder();
            assertTrue(order.markExpired());
            assertEquals(OrderStatus.EXPIRED, order.getStatus());
        }

        @Test
        void canFail() {
            Order order = newOrder();
            assertTrue(order.markFailed());
            assertEquals(OrderStatus.FAILED, order.getStatus());
        }
    }

    @Nested
    class DuplicateEvents {

        @Test
        void payingTwiceIsANoOp() {
            Order order = newOrder();
            order.markPaid();

            // Second "settled" webhook: no exception, but reports nothing changed.
            assertFalse(order.markPaid());
            assertEquals(OrderStatus.PAID, order.getStatus());
        }

        @Test
        void expiringTwiceIsANoOp() {
            Order order = newOrder();
            order.markExpired();
            assertFalse(order.markExpired());
        }
    }

    @Nested
    class LatePayment {

        @Test
        void expiredOrderCanStillBePaid() {
            Order order = newOrder();
            order.markExpired();

            assertTrue(order.markPaid());
            assertEquals(OrderStatus.PAID, order.getStatus());
        }

        @Test
        void expiredOrderCannotFail() {
            Order order = newOrder();
            order.markExpired();
            assertThrows(InvalidStatusTransitionException.class, order::markFailed);
        }
    }

    @Nested
    class TerminalStates {

        @Test
        void paidOrderCannotExpire() {
            Order order = newOrder();
            order.markPaid();

            InvalidStatusTransitionException e = assertThrows(InvalidStatusTransitionException.class,
                    order::markExpired);
            assertEquals(OrderStatus.PAID, e.getFrom());
            assertEquals(OrderStatus.EXPIRED, e.getTo());
            assertEquals(OrderStatus.PAID, order.getStatus(), "status must not change on a rejected transition");
        }

        @Test
        void paidOrderCannotFail() {
            Order order = newOrder();
            order.markPaid();
            assertThrows(InvalidStatusTransitionException.class, order::markFailed);
        }

        @Test
        void failedOrderCannotBePaid() {
            Order order = newOrder();
            order.markFailed();
            assertThrows(InvalidStatusTransitionException.class, order::markPaid);
            assertEquals(OrderStatus.FAILED, order.getStatus());
        }

        @Test
        void failedOrderCannotExpire() {
            Order order = newOrder();
            order.markFailed();
            assertThrows(InvalidStatusTransitionException.class, order::markExpired);
        }
    }

    @Test
    void onlyPaidAndFailedAreTerminal() {
        assertTrue(OrderStatus.PAID.isTerminal());
        assertTrue(OrderStatus.FAILED.isTerminal());
        assertFalse(OrderStatus.PENDING.isTerminal());
        assertFalse(OrderStatus.EXPIRED.isTerminal());
    }
}
