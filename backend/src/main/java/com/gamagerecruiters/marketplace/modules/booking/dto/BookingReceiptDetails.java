package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Read-only receipt display details of one booking, taken from the booking's own price snapshot, so they never
 * change after the booking was created (WP05-DEF-007, for the WP07 customer receipt).
 * Holds no address, notes or contact details. Customer and provider names come from the auth module
 * ({@code UserInternalService}), not from the booking.
 *
 * @param bookingId       booking id
 * @param bookingRef      booking reference (BK-…)
 * @param serviceTitle    service title captured at booking creation
 * @param slotStart       booked start (UTC)
 * @param slotEnd         booked end (UTC)
 * @param durationMinutes service duration captured at booking creation
 * @param pricingModel    pricing model captured at booking creation (e.g. FIXED)
 * @param basePrice       base price captured at booking creation
 * @param addOns          selected add-ons with their captured prices (never null)
 * @param totalPrice      total price captured at booking creation
 * @param currency        currency (LKR)
 */
public record BookingReceiptDetails(
        String bookingId,
        String bookingRef,
        String serviceTitle,
        Instant slotStart,
        Instant slotEnd,
        int durationMinutes,
        String pricingModel,
        BigDecimal basePrice,
        List<ReceiptAddOn> addOns,
        BigDecimal totalPrice,
        String currency
) {

    public BookingReceiptDetails {
        addOns = addOns == null ? List.of() : List.copyOf(addOns);
    }

    /** One selected add-on as shown on the receipt. */
    public record ReceiptAddOn(String title, BigDecimal price) {
    }
}
