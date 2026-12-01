package com.gamagerecruiters.marketplace.modules.booking.domain;

import java.math.BigDecimal;

import org.springframework.data.annotation.PersistenceCreator;

/** One add-on selected at booking time, as priced then. */
public record BookingAddOnSnapshot(
        String addOnId,
        String title,
        BigDecimal extraPrice,
        int extraDurationMinutes
) {

    /** Used by MongoDB when reading: a missing {@code extraDurationMinutes} (old test data) is read as 0. */
    @PersistenceCreator
    public BookingAddOnSnapshot(String addOnId, String title, BigDecimal extraPrice, Integer extraDurationMinutes) {
        this(addOnId, title, extraPrice, extraDurationMinutes == null ? 0 : extraDurationMinutes.intValue());
    }
}
