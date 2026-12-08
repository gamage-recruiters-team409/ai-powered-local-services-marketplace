package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * One row of My Bookings (customer or provider). No address. Local times are Asia/Colombo.
 * {@code seriesId} and {@code responseDeadline} let the provider Requests list group recurring requests and order
 * them by deadline from the list alone (no per-row detail call). {@code categoryId} lets the lists show the
 * service category's icon.
 */
public record BookingListItem(
        String id,
        String ref,
        BookingStatus status,
        String listingId,
        String serviceTitle,
        String customerId,
        String providerId,
        Instant slotStart,
        Instant slotEnd,
        String localDate,
        String localStart,
        String localEnd,
        BigDecimal totalPrice,
        String currency,
        String district,
        Instant createdAt,
        String seriesId,
        Instant responseDeadline,
        String categoryId
) {
}
