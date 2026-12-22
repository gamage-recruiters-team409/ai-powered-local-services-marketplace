package com.gamagerecruiters.marketplace.modules.booking.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.PersistenceCreator;

/**
 * Immutable price, commission and duration captured from the listing when the booking was created
 * (FR-BOOK-003). Later listing or category changes never alter it; WP07 charges this amount.
 *
 * @param totalPrice     base price + selected add-ons: the full amount for the booked duration
 * @param currency       platform currency (LKR)
 * @param commissionRate category commission rate at booking time
 */
public record BookingPriceSnapshot(
        String serviceTitle,
        String categoryId,
        String pricingModel,
        BigDecimal basePrice,
        List<BookingAddOnSnapshot> addOns,
        BigDecimal totalPrice,
        String currency,
        BigDecimal commissionRate,
        int durationMinutes,
        Instant capturedAt
) {

    public static final String PLATFORM_CURRENCY = "LKR";

    public BookingPriceSnapshot {
        addOns = addOns == null ? List.of() : List.copyOf(addOns);
    }

    /**
     * Used by MongoDB when reading a booking. Bookings saved before the full snapshot existed (early test data)
     * have no {@code durationMinutes}; a missing number is read as 0 instead of failing the whole booking read
     * (MappingInstantiationException). New bookings always store the real value.
     */
    @PersistenceCreator
    public BookingPriceSnapshot(String serviceTitle, String categoryId, String pricingModel, BigDecimal basePrice,
                                List<BookingAddOnSnapshot> addOns, BigDecimal totalPrice, String currency,
                                BigDecimal commissionRate, Integer durationMinutes, Instant capturedAt) {
        this(serviceTitle, categoryId, pricingModel, basePrice, addOns, totalPrice, currency, commissionRate,
                durationMinutes == null ? 0 : durationMinutes.intValue(), capturedAt);
    }
}
