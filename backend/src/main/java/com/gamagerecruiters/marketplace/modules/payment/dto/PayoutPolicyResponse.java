package com.gamagerecruiters.marketplace.modules.payment.dto;

import java.math.BigDecimal;

/**
 * Exposes the configured manual payout policy to authenticated providers.
 *
 * <p>
 * The policy supports client-side validation and display.
 * Final payout authorization and financial validation remain
 * the responsibility of the backend.
 * </p>
 *
 * @param currency      supported payout currency
 * @param minimumAmount minimum amount for a new payout request
 */
public record PayoutPolicyResponse(
        String currency,
        BigDecimal minimumAmount) {
}