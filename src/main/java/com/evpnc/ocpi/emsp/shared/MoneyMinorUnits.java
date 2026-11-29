package com.evpnc.ocpi.emsp.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/**
 * Exact monetary conversion from decimal OCPI prices to integer minor units (DP-8).
 */
public final class MoneyMinorUnits {

    private MoneyMinorUnits() {
    }

    public static long toMinorUnits(BigDecimal amount, String currencyCode) {
        if (amount == null) {
            return 0L;
        }
        int fractionDigits = resolveFractionDigits(currencyCode);
        return amount.movePointRight(fractionDigits)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    private static int resolveFractionDigits(String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            return 2;
        }
        try {
            int digits = Currency.getInstance(currencyCode.toUpperCase(java.util.Locale.ROOT))
                    .getDefaultFractionDigits();
            return digits >= 0 ? digits : 2;
        } catch (IllegalArgumentException ex) {
            return 2;
        }
    }
}
