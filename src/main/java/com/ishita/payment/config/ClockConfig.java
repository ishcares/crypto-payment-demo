package com.ishita.payment.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Code that needs "now" asks for this Clock instead of calling Instant.now() directly.
 * In tests we pass a fixed clock, so time-based rules ("expires in under 2 minutes")
 * can be tested exactly, without waiting or flaky timing.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
