package com.ishita.payment;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@OpenAPIDefinition(info = @Info(
		title = "Crypto Payment Demo API",
		version = "0.1",
		description = "Merchant orders paid in Bitcoin through BTCPay Server"))
public class CryptoPaymentDemoApplication {

	public static void main(String[] args) {
		// Run in UTC regardless of the machine's zone. Payment timestamps must mean the same thing
		// on every server, and the PostgreSQL driver sends the JVM zone to the database: some
		// machines report legacy names (e.g. "Asia/Calcutta") that PostgreSQL rejects.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(CryptoPaymentDemoApplication.class, args);
	}

}
