package com.evpnc.ocpi.emsp.shared;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides a UTC system clock bean for deterministic timestamp generation.
 */
@Configuration
public class ClockConfiguration {

    @Bean
    public Clock systemUtcClock() {
        return Clock.systemUTC();
    }
}
