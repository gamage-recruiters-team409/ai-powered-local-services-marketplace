package com.gamagerecruiters.marketplace.modules.operations.port.adapter;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.operations.port.LateStartsPort;

/**
 * Real late-starts source backed by the WP05 {@link BookingStatsFacade#findLateStarts(int, String)}.
 */
@Component
@Primary
public class BookingStatsLateStartsAdapter implements LateStartsPort {

    private static final Logger log = LoggerFactory.getLogger(BookingStatsLateStartsAdapter.class);

    private final BookingStatsFacade bookingStats;

    public BookingStatsLateStartsAdapter(BookingStatsFacade bookingStats) {
        this.bookingStats = bookingStats;
    }

    @Override
    public Result findLateStarts(int limit) {
        try {
            List<LateStart> rows = bookingStats.findLateStarts(limit, null).stream()
                    .map(l -> new LateStart(
                            l.bookingId(),
                            l.ref(),
                            l.serviceTitle(),
                            l.customerId(),
                            l.providerId(),
                            l.slotStart(),
                            l.minutesLate()))
                    .toList();
            return Result.available(rows);
        } catch (RuntimeException e) {
            log.warn("event=OPS_LATE_STARTS_SOURCE_FAILED cause={}", e.getClass().getSimpleName());
            return Result.unavailable("Late-starts source failed for this request (WP05 BookingStatsFacade.findLateStarts).");
        }
    }
}
