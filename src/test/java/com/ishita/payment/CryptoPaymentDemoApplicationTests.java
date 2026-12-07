package com.ishita.payment;

import org.junit.jupiter.api.Test;

/**
 * Smoke test: the whole application starts. Because ddl-auto=validate, this also proves the
 * Flyway migrations and the JPA entities agree with each other.
 */
class CryptoPaymentDemoApplicationTests extends AbstractIntegrationTest {

	@Test
	void contextLoads() {
	}

}
