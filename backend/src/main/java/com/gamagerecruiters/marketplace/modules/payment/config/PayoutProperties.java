package com.gamagerecruiters.marketplace.modules.payment.config;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Defines the configurable minimum amount for new manual payout requests.
 *
 * <p>
 * Invalid monetary configuration prevents application startup rather
 * than allowing unsafe payout processing.
 * </p>
 */
@Component
public class PayoutProperties {

    private final BigDecimal minimumAmount;

    public PayoutProperties(
            @Value("${app.payment.payout.minimum-amount:5000.00}") BigDecimal minimumAmount) {

        if (minimumAmount == null
                || minimumAmount.signum() <= 0
                || minimumAmount.stripTrailingZeros().scale() > 2
                || minimumAmount.compareTo(
                        new BigDecimal("999999999999.99")) > 0) {

            throw new IllegalArgumentException(
                    "Minimum payout amount must be positive, "
                            + "with at most twelve integer digits "
                            + "and two decimal places");
        }

        this.minimumAmount = minimumAmount.setScale(
                2, RoundingMode.UNNECESSARY);
    }

    public BigDecimal getMinimumAmount() {
        return minimumAmount;
    }
}