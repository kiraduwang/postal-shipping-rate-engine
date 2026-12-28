package com.shiprule.config;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * Locale-independent USD currency formatting helper for Thymeleaf templates.
 * Uses exact BigDecimal scaling from integer cents rather than binary floating-point division.
 */
@Component("moneyFormatter")
public class MoneyFormatter {

    public String usd(long cents) {
        BigDecimal dollars = BigDecimal.valueOf(cents, 2);
        NumberFormat format = NumberFormat.getCurrencyInstance(Locale.US);
        return format.format(dollars);
    }

    public String signedDeltaUsd(long deltaCents) {
        if (deltaCents == 0L) {
            return "$0.00";
        }
        String formatted = usd(Math.abs(deltaCents));
        return deltaCents > 0L ? "+" + formatted : "-" + formatted;
    }
}
