package com.ishita.payment.service;

import com.ishita.payment.config.PaymentProperties;
import com.ishita.payment.entity.Order;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.exception.OrderValidationException;
import com.ishita.payment.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final BigDecimal VALID_AMOUNT = new BigDecimal("100.00");

    @Mock
    private OrderRepository orderRepository;

    private OrderService orderService;

    // Built by hand instead of @InjectMocks: the service also needs a PaymentProperties,
    // and writing the constructor call out makes the test's setup obvious.
    @BeforeEach
    void setUp() {
        orderService = new OrderService(orderRepository, new PaymentProperties(Set.of("USD", "INR", "JPY"), null, null));
    }

    private void repositoryReturnsWhatItSaves() {
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    // ---- Happy path ------------------------------------------------------------------------

    @Test
    void createsPendingOrder() {
        repositoryReturnsWhatItSaves();

        Order result = orderService.createOrder("Bitcoin Checkout", VALID_AMOUNT, "USD");

        assertEquals("Bitcoin Checkout", result.getProductName());
        assertEquals(VALID_AMOUNT, result.getAmount());
        assertEquals("USD", result.getCurrency());
        assertEquals(OrderStatus.PENDING, result.getStatus());
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void normalisesNameAndCurrencyBeforeSaving() {
        repositoryReturnsWhatItSaves();

        orderService.createOrder("  Bitcoin Checkout  ", VALID_AMOUNT, " inr ");

        // ArgumentCaptor: grab the object the service actually passed to save().
        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(captor.capture());
        assertEquals("Bitcoin Checkout", captor.getValue().getProductName());
        assertEquals("INR", captor.getValue().getCurrency());
    }

    @Test
    void acceptsTrailingZerosBeyondCurrencyDecimals() {
        repositoryReturnsWhatItSaves();
        // 10.500 is really 10.50, so it is a valid USD amount.
        orderService.createOrder("Item", new BigDecimal("10.500"), "USD");
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void acceptsWholeAmountForZeroDecimalCurrency() {
        repositoryReturnsWhatItSaves();
        orderService.createOrder("Item", new BigDecimal("1500"), "JPY");
        verify(orderRepository).save(any(Order.class));
    }

    // ---- Product name ----------------------------------------------------------------------

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsBlankProductName(String productName) {
        assertRejected(productName, VALID_AMOUNT, "USD", "Product name");
    }

    @Test
    void rejectsTooLongProductName() {
        String longName = "x".repeat(OrderService.MAX_PRODUCT_NAME_LENGTH + 1);
        assertRejected(longName, VALID_AMOUNT, "USD", "at most");
    }

    // ---- Amount ----------------------------------------------------------------------------

    @Test
    void rejectsNullAmount() {
        assertRejected("Item", null, "USD", "greater than zero");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01"})
    void rejectsZeroOrNegativeAmount(String amount) {
        assertRejected("Item", new BigDecimal(amount), "USD", "greater than zero");
    }

    @Test
    void rejectsMoreDecimalsThanCurrencyAllows() {
        assertRejected("Item", new BigDecimal("10.999"), "USD", "decimal places");
    }

    @Test
    void rejectsDecimalsForZeroDecimalCurrency() {
        assertRejected("Item", new BigDecimal("10.5"), "JPY", "decimal places");
    }

    @Test
    void rejectsAmountTooLargeForTheDatabaseColumn() {
        assertRejected("Item", new BigDecimal("1" + "0".repeat(OrderService.MAX_INTEGER_DIGITS)), "USD", "too large");
    }

    // ---- Currency --------------------------------------------------------------------------

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void rejectsBlankCurrency(String currency) {
        assertRejected("Item", VALID_AMOUNT, currency, "must not be empty");
    }

    @Test
    void rejectsUnknownCurrencyAndKeepsCause() {
        OrderValidationException e = assertThrows(OrderValidationException.class,
                () -> orderService.createOrder("Item", VALID_AMOUNT, "XYZ1"));
        assertTrue(e.getMessage().contains("Unknown currency"));
        assertTrue(e.getCause() instanceof IllegalArgumentException, "original exception should be the cause");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void rejectsRealCurrencyThatIsNotAllowed() {
        // EUR is a valid ISO code, but this test's config only allows USD, INR, JPY.
        assertRejected("Item", VALID_AMOUNT, "EUR", "not supported");
    }

    @Test
    void rejectsCryptoTickerAsPriceCurrency() {
        // Orders are priced in fiat; BTCPay converts to BTC on the invoice.
        assertRejected("Item", VALID_AMOUNT, "BTC", "Unknown currency");
    }

    // ---- Helper ----------------------------------------------------------------------------

    /** Asserts the order is rejected with a message containing {@code expectedText} and nothing is saved. */
    private void assertRejected(String name, BigDecimal amount, String currency, String expectedText) {
        OrderValidationException e = assertThrows(OrderValidationException.class,
                () -> orderService.createOrder(name, amount, currency));
        assertTrue(e.getMessage().contains(expectedText),
                () -> "expected message to contain '" + expectedText + "' but was: " + e.getMessage());
        verify(orderRepository, never()).save(any());
    }
}
