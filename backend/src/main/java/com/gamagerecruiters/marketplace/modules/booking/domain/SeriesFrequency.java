package com.gamagerecruiters.marketplace.modules.booking.domain;

import java.time.LocalDate;

/** How often a recurring booking repeats (C-10). */
public enum SeriesFrequency {
    WEEKLY,
    EVERY_2_WEEKS,
    /** Same day of the month; a shorter month uses its last day (31 Jan → 28 Feb). */
    MONTHLY;

    /** Date of visit {@code index} (0 = the first visit), always counted from the first date. */
    public LocalDate dateOf(LocalDate first, int index) {
        return switch (this) {
            case WEEKLY -> first.plusWeeks(index);
            case EVERY_2_WEEKS -> first.plusWeeks(2L * index);
            case MONTHLY -> first.plusMonths(index);
        };
    }
}
