package com.gamagerecruiters.marketplace.modules.booking.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Recurring booking limits (C-10, settings agreed with WP09): at most 8 visits, all within 3 months. */
@Component
public class SeriesPolicy {

    /** A series has at least two visits; one visit is a normal booking. */
    public static final int MIN_VISITS = 2;

    private final int maxVisits;
    private final int maxMonths;

    public SeriesPolicy(@Value("${booking.series.max-occurrences:8}") int maxVisits,
                        @Value("${booking.series.max-months:3}") int maxMonths) {
        if (maxVisits < MIN_VISITS || maxMonths < 1) {
            throw new IllegalArgumentException("Invalid booking.series settings");
        }
        this.maxVisits = maxVisits;
        this.maxMonths = maxMonths;
    }

    public int maxVisits() {
        return maxVisits;
    }

    public int maxMonths() {
        return maxMonths;
    }
}
