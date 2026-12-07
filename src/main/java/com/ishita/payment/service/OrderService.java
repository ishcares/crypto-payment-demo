package com.ishita.payment.service;

import com.ishita.payment.config.PaymentProperties;
import com.ishita.payment.entity.Order;
import com.ishita.payment.exception.OrderNotFoundException;
import com.ishita.payment.exception.OrderValidationException;
import com.ishita.payment.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Locale;
import java.util.UUID;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    static final int MAX_PRODUCT_NAME_LENGTH = 255;
    static final int MAX_INTEGER_DIGITS = 17;

    private final OrderRepository orderRepository;
    private final PaymentProperties paymentProperties;

    public OrderService(OrderRepository orderRepository, PaymentProperties paymentProperties) {
        this.orderRepository = orderRepository;
        this.paymentProperties = paymentProperties;
    }

    @Transactional
    public Order createOrder(String productName, BigDecimal amount, String currencyCode) {
        String cleanName = validateProductName(productName);
        Currency currency = validateCurrency(currencyCode);
        validateAmount(amount, currency);

        Order saved = orderRepository.save(new Order(cleanName, amount, currency.getCurrencyCode()));
        log.info("Created order {} for {} {}", saved.getId(), saved.getAmount(), saved.getCurrency());
        return saved;
    }

    // readOnly = true: a hint that lets Hibernate skip change-tracking, since nothing is modified.
    @Transactional(readOnly = true)
    public Order getOrder(UUID orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    private String validateProductName(String productName) {
        if (productName == null || productName.isBlank()) {
            throw new OrderValidationException("Product name must not be empty");
        }
        String trimmed = productName.trim();
        if (trimmed.length() > MAX_PRODUCT_NAME_LENGTH) {
            throw new OrderValidationException(
                    "Product name must be at most " + MAX_PRODUCT_NAME_LENGTH + " characters");
        }
        return trimmed;
    }

    private Currency validateCurrency(String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new OrderValidationException("Currency code must not be empty");
        }
        String code = currencyCode.trim().toUpperCase(Locale.ROOT);

        Currency currency;
        try {
            currency = Currency.getInstance(code);
        } catch (IllegalArgumentException e) {
            // Keep the original exception as the cause, so the stack trace isn't lost.
            throw new OrderValidationException("Unknown currency code: " + code, e);
        }

        if (!paymentProperties.allowedCurrencies().contains(code)) {
            throw new OrderValidationException("Currency not supported: " + code
                    + ". Supported: " + paymentProperties.allowedCurrencies());
        }
        return currency;
    }

    private void validateAmount(BigDecimal amount, Currency currency) {
        if (amount == null || amount.signum() <= 0) {
            throw new OrderValidationException("Amount must be greater than zero");
        }
        // USD has 2 decimal places, JPY has 0. "10.999 USD" is not a real price.
        // stripTrailingZeros() so that "10.500" still counts as 2 decimals.
        int decimals = Math.max(0, amount.stripTrailingZeros().scale());
        if (decimals > currency.getDefaultFractionDigits()) {
            throw new OrderValidationException("Amount " + amount.toPlainString() + " has too many decimal places for "
                    + currency.getCurrencyCode() + " (max " + currency.getDefaultFractionDigits() + ")");
        }
        // The column is NUMERIC(19,2): at most 17 digits before the decimal point.
        // Reject here with a clear message instead of letting the database throw a 500 later.
        int integerDigits = amount.precision() - amount.scale();
        if (integerDigits > MAX_INTEGER_DIGITS) {
            throw new OrderValidationException("Amount is too large");
        }
    }
}
