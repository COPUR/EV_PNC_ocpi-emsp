package com.evpnc.ocpi.emsp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point for the EV_PNC OCPI 2.2.1 eMSP server.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class OcpiEmspApplication {

    public static void main(String[] args) {
        SpringApplication.run(OcpiEmspApplication.class, args);
    }
}
