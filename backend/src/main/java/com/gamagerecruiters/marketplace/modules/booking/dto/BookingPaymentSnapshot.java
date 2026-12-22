package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * Trusted payment values for WP07 checkout, read from the booking (never from the frontend).
 *
 * @param categoryId      service category captured at booking creation (null for bookings saved without it)
 * @param amount          total price captured from the listing at booking creation (immutable)
 * @param currency        LKR
 * @param commissionRate  category commission rate captured at booking creation
 * @param priceCapturedAt when the price snapshot was taken
 * @param acceptedAt      when the provider accepted (null before acceptance)
 * @param paymentDueAt    payment deadline (acceptedAt + payment window; null before acceptance)
 */
public record BookingPaymentSnapshot(
        String bookingId,
        String bookingRef,
        String customerId,
        String providerId,
        String listingId,
        String categoryId,
        BookingStatus status,
        BigDecimal amount,
        String currency,
        BigDecimal commissionRate,
        Instant priceCapturedAt,
        Instant acceptedAt,
        Instant paymentDueAt
) {

    /** Same snapshot without {@code categoryId} (kept so existing callers still compile; categoryId is null). */
    public BookingPaymentSnapshot(String bookingId, String bookingRef, String customerId, String providerId,
                                  String listingId, BookingStatus status, BigDecimal amount, String currency,
                                  BigDecimal commissionRate, Instant priceCapturedAt, Instant acceptedAt,
                                  Instant paymentDueAt) {
        this(bookingId, bookingRef, customerId, providerId, listingId, null, status, amount, currency,
                commissionRate, priceCapturedAt, acceptedAt, paymentDueAt);
    }
}
