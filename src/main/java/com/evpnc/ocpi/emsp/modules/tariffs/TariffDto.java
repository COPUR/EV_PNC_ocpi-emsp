package com.evpnc.ocpi.emsp.modules.tariffs;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * OCPI 2.2.1 Tariff payload.
 */
public record TariffDto(
        @JsonProperty("country_code") String countryCode,
        @JsonProperty("party_id") String partyId,
        String id,
        String currency,
        String type,
        List<TariffElementDto> elements,
        @JsonProperty("last_updated") Instant lastUpdated) {

    public record TariffElementDto(
            @JsonProperty("price_components") List<PriceComponentDto> priceComponents) {
    }

    public record PriceComponentDto(
            String type,
            BigDecimal price,
            BigDecimal vat,
            @JsonProperty("step_size") Integer stepSize) {
    }
}
