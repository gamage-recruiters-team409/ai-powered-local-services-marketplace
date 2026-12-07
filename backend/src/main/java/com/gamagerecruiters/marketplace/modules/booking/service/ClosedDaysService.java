package com.gamagerecruiters.marketplace.modules.booking.service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.availability.dto.BlockedDateResponse;
import com.gamagerecruiters.marketplace.modules.availability.dto.ProviderSchedule;
import com.gamagerecruiters.marketplace.modules.availability.dto.WeeklyHoursResponse;
import com.gamagerecruiters.marketplace.modules.availability.service.AvailabilityFacade;
import com.gamagerecruiters.marketplace.modules.booking.dto.ClosedDaysResponse;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Closed days for the booking calendars: weekly days off and blocked dates in one call, so a calendar
 * month needs one request instead of one slot lookup per day.
 */
@Service
public class ClosedDaysService {

    /** A calendar shows at most 6 weeks; a little extra room for clients that ask for a whole range. */
    static final int MAX_RANGE_DAYS = 62;

    private final AvailabilityFacade availabilityFacade;

    public ClosedDaysService(AvailabilityFacade availabilityFacade) {
        this.availabilityFacade = availabilityFacade;
    }

    public ClosedDaysResponse getClosedDays(String providerId, String fromText, String toText) {
        if (providerId == null || providerId.isBlank()) {
            throw badRequest("INVALID_PROVIDER", "providerId is required");
        }
        LocalDate from = parse(fromText, "from");
        LocalDate to = parse(toText, "to");
        if (to.isBefore(from)) {
            throw badRequest("INVALID_DATE_RANGE", "to must be on or after from");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            throw badRequest("INVALID_DATE_RANGE", "The range can be at most " + MAX_RANGE_DAYS + " days");
        }
        String id = providerId.trim();

        Set<DayOfWeek> working = EnumSet.noneOf(DayOfWeek.class);
        ProviderSchedule schedule = availabilityFacade.getSchedule(id);
        if (schedule != null && schedule.weeklyHours() != null) {
            for (WeeklyHoursResponse day : schedule.weeklyHours()) {
                if (day != null && day.enabled() && day.dayOfWeek() != null) {
                    working.add(day.dayOfWeek());
                }
            }
        }

        Set<String> blocked = new TreeSet<>();
        List<BlockedDateResponse> blockedDates = availabilityFacade.getBlockedDates(id, from, to);
        if (blockedDates != null) {
            for (BlockedDateResponse b : blockedDates) {
                if (b != null && b.date() != null) {
                    blocked.add(b.date().toString());
                }
            }
        }

        List<String> daysOff = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (!working.contains(day.getDayOfWeek())) {
                daysOff.add(day.toString());
            }
        }
        return new ClosedDaysResponse(id, from.toString(), to.toString(), daysOff, List.copyOf(blocked));
    }

    private static LocalDate parse(String value, String name) {
        if (value == null || value.isBlank()) {
            throw badRequest("INVALID_DATE", name + " is required (yyyy-MM-dd)");
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw badRequest("INVALID_DATE", name + " must be a valid date in yyyy-MM-dd format");
        }
    }

    private static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }
}
