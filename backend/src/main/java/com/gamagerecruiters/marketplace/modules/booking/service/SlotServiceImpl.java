package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.availability.dto.ProviderSchedule;
import com.gamagerecruiters.marketplace.modules.availability.dto.WeeklyHoursResponse;
import com.gamagerecruiters.marketplace.modules.availability.service.AvailabilityFacade;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.AvailableSlotsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.TimeSlot;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

/**
 * Builds bookable slots from: the provider's weekly hours for that day, blocked dates,
 * the 3-hour minimum notice (C-01), and existing bookings plus the provider's buffer (C-03).
 * The proposed time of a pending, unexpired reschedule request is held like a booking (C-03, WP05-DEF-004), so
 * nobody else can take it while the other party decides; it is released on approve, reject, withdraw or expiry.
 */
@Service
public class SlotServiceImpl implements SlotService {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Colombo");

    /** Slots start every 30 minutes inside working hours. */
    static final int SLOT_STEP_MINUTES = 30;

    /** C-01: a booking must start at least 3 hours from now. */
    static final Duration MIN_NOTICE = Duration.ofHours(3);

    /** How far ahead customers can look for slots. */
    static final int MAX_DAYS_AHEAD = 365;

    static final int MIN_DURATION_MINUTES = 1;
    static final int MAX_DURATION_MINUTES = BookingDurationPolicy.MAX_SCHEDULED_MINUTES;

    /**
     * Bookings that hold the provider's time: every open (unresolved) booking status from the
     * Booking lifecycle – PENDING_PROVIDER, AWAITING_PAYMENT, CONFIRMED, IN_PROGRESS,
     * COMPLETION_PENDING and DISPUTED. Uses {@link BookingStatus#OPEN_STATUSES} so slot conflicts
     * follow the same lifecycle contract as the rest of the booking module.
     * Only final or resolved bookings release the time: DECLINED, EXPIRED, CANCELLED_BY_CUSTOMER,
     * CANCELLED_BY_PROVIDER, COMPLETED, REFUNDED and PARTIALLY_REFUNDED.
     */
    public static final Set<BookingStatus> TIME_BLOCKING_STATUSES = BookingStatus.OPEN_STATUSES;

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final AvailabilityFacade availabilityFacade;
    private final BookingRepository bookingRepository;
    private final Clock clock;

    @Autowired
    public SlotServiceImpl(AvailabilityFacade availabilityFacade, BookingRepository bookingRepository) {
        this(availabilityFacade, bookingRepository, Clock.system(BUSINESS_ZONE));
    }

    SlotServiceImpl(AvailabilityFacade availabilityFacade, BookingRepository bookingRepository, Clock clock) {
        this.availabilityFacade = availabilityFacade;
        this.bookingRepository = bookingRepository;
        this.clock = clock;
    }

    @Override
    public AvailableSlotsResponse getAvailableSlots(String providerId, String dateText, String durationText) {
        return getAvailableSlots(providerId, dateText, durationText, null);
    }

    @Override
    public AvailableSlotsResponse getAvailableSlots(String providerId, String dateText, String durationText,
                                                    String excludeBookingId) {
        if (providerId == null || providerId.isBlank()) {
            throw badRequest("INVALID_PROVIDER", "providerId is required");
        }
        LocalDate date = parseDate(dateText);
        int duration = parseDuration(durationText);

        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        if (date.isBefore(today) || date.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw badRequest("INVALID_DATE", "date must be between today and " + MAX_DAYS_AHEAD + " days ahead");
        }

        ProviderSchedule schedule = availabilityFacade.getSchedule(providerId);
        int buffer = schedule.bufferMinutes();

        if (availabilityFacade.isDateBlocked(providerId, date)) {
            return response(providerId, date, duration, buffer, "BLOCKED", List.of());
        }

        WeeklyHoursResponse hours = hoursFor(schedule, date);
        if (!isWorking(hours)) {
            return response(providerId, date, duration, buffer, "DAY_OFF", List.of());
        }

        Instant workStart = startOf(date, hours);
        Instant workEnd = endOf(date, hours);
        Duration bufferDuration = Duration.ofMinutes(buffer);

        // Bookings that could touch this day once the buffer is added on both sides.
        Instant from = workStart.minus(bufferDuration);
        Instant to = workEnd.plus(bufferDuration);
        List<Booking> existing = bookingRepository
                .findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                        providerId, TIME_BLOCKING_STATUSES, to, from);
        // WP05-DEF-004: proposed times of pending reschedule requests that touch this day are held too.
        List<Booking> withPendingReschedule = bookingRepository.findWithPendingRescheduleInRange(
                List.of(providerId), TIME_BLOCKING_STATUSES, to, from, Instant.now(clock));
        return buildSlots(providerId, date, duration, schedule, false,
                busyIntervals(existing, withPendingReschedule), excludeBookingId);
    }

    @Override
    public Map<NextAvailableQuery, Instant> findNextAvailableStarts(Collection<NextAvailableQuery> queries,
                                                                    int daysAhead) {
        if (queries == null || queries.isEmpty() || daysAhead < 1) {
            return Map.of();
        }
        LocalDate today = LocalDate.now(clock.withZone(BUSINESS_ZONE));
        int horizon = Math.min(daysAhead, MAX_DAYS_AHEAD);
        LocalDate last = today.plusDays(horizon - 1L);

        Set<NextAvailableQuery> valid = new LinkedHashSet<>();
        Set<String> providerIds = new LinkedHashSet<>();
        for (NextAvailableQuery query : queries) {
            if (query == null || query.providerId() == null || query.providerId().isBlank()) {
                continue;
            }
            int minutes = query.durationMinutes();
            if (minutes < MIN_DURATION_MINUTES || !BookingDurationPolicy.isSchedulable(minutes)) {
                continue;
            }
            valid.add(query);
            providerIds.add(query.providerId());
        }
        if (valid.isEmpty()) {
            return Map.of();
        }

        Map<String, ProviderSchedule> schedules = availabilityFacade.getSchedules(providerIds);
        Map<String, Set<LocalDate>> blockedDates = availabilityFacade.getBlockedDates(providerIds, today, last);
        Instant from = today.atStartOfDay(BUSINESS_ZONE).toInstant().minus(Duration.ofDays(1));
        Instant to = last.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant().plus(Duration.ofDays(1));
        List<Booking> bookings = bookingRepository.findOpenBookingsForProvidersInRange(
                providerIds, TIME_BLOCKING_STATUSES, to, from);
        List<Booking> withPendingReschedule = bookingRepository.findWithPendingRescheduleInRange(
                providerIds, TIME_BLOCKING_STATUSES, to, from, Instant.now(clock));
        Map<String, List<BusyInterval>> busyByProvider = new HashMap<>();
        for (BusyInterval busy : busyIntervals(bookings, withPendingReschedule)) {
            busyByProvider.computeIfAbsent(busy.providerId(), ignored -> new ArrayList<>()).add(busy);
        }

        Map<NextAvailableQuery, Instant> result = new LinkedHashMap<>();
        for (NextAvailableQuery query : valid) {
            ProviderSchedule schedule = schedules.get(query.providerId());
            if (schedule == null) {
                continue;
            }
            Set<LocalDate> blocked = blockedDates.getOrDefault(query.providerId(), Set.of());
            List<BusyInterval> existing = busyByProvider.getOrDefault(query.providerId(), List.of());
            int duration = BookingDurationPolicy.toScheduledMinutes(query.durationMinutes());
            for (int day = 0; day < horizon; day++) {
                LocalDate date = today.plusDays(day);
                AvailableSlotsResponse response = buildSlots(query.providerId(), date, duration, schedule,
                        blocked.contains(date), existing, null);
                if (!response.slots().isEmpty()) {
                    result.put(query, response.slots().get(0).start());
                    break;
                }
            }
        }
        return result;
    }

    private AvailableSlotsResponse buildSlots(String providerId, LocalDate date, int duration,
                                              ProviderSchedule schedule, boolean blocked,
                                              List<BusyInterval> existing, String excludeBookingId) {
        int buffer = schedule == null ? 0 : schedule.bufferMinutes();
        if (schedule == null) {
            return response(providerId, date, duration, buffer, "DAY_OFF", List.of());
        }
        if (blocked) {
            return response(providerId, date, duration, buffer, "BLOCKED", List.of());
        }
        WeeklyHoursResponse hours = hoursFor(schedule, date);
        if (!isWorking(hours)) {
            return response(providerId, date, duration, buffer, "DAY_OFF", List.of());
        }

        Instant workStart = startOf(date, hours);
        Instant workEnd = endOf(date, hours);
        Instant earliestStart = Instant.now(clock).plus(MIN_NOTICE);
        Duration bufferDuration = Duration.ofMinutes(buffer);
        // The excluded booking (the one being rescheduled) frees both its own slot and its own pending proposal.
        List<BusyInterval> relevant = existing == null
                ? List.of()
                : existing.stream()
                        .filter(b -> excludeBookingId == null || !excludeBookingId.equals(b.bookingId()))
                        .toList();

        List<TimeSlot> slots = new ArrayList<>();
        Duration length = Duration.ofMinutes(duration);
        for (Instant start = workStart; !start.plus(length).isAfter(workEnd);
             start = start.plus(Duration.ofMinutes(SLOT_STEP_MINUTES))) {
            Instant end = start.plus(length);
            if (start.isBefore(earliestStart) || overlapsExisting(start, end, relevant, bufferDuration)) {
                continue;
            }
            slots.add(new TimeSlot(start, end, local(start), local(end)));
        }
        return response(providerId, date, duration, buffer, "WORKING", slots);
    }

    private static WeeklyHoursResponse hoursFor(ProviderSchedule schedule, LocalDate date) {
        return schedule.weeklyHours().stream()
                .filter(h -> h.dayOfWeek() == date.getDayOfWeek())
                .findFirst()
                .orElse(null);
    }

    private static boolean isWorking(WeeklyHoursResponse hours) {
        return hours != null && hours.enabled() && hours.startTime() != null && hours.endTime() != null;
    }

    private static Instant startOf(LocalDate date, WeeklyHoursResponse hours) {
        return date.atTime(LocalTime.parse(hours.startTime())).atZone(BUSINESS_ZONE).toInstant();
    }

    private static Instant endOf(LocalDate date, WeeklyHoursResponse hours) {
        return date.atTime(LocalTime.parse(hours.endTime())).atZone(BUSINESS_ZONE).toInstant();
    }

    @Override
    public boolean isSlotAvailable(String providerId, Instant slotStart, int durationMinutes) {
        return isSlotAvailable(providerId, slotStart, durationMinutes, null);
    }

    @Override
    public boolean isSlotAvailable(String providerId, Instant slotStart, int durationMinutes,
                                   String excludeBookingId) {
        if (slotStart == null) {
            return false;
        }
        LocalDate date = slotStart.atZone(BUSINESS_ZONE).toLocalDate();
        AvailableSlotsResponse available = getAvailableSlots(providerId, date.toString(),
                String.valueOf(durationMinutes), excludeBookingId);
        return available.slots().stream().anyMatch(slot -> slot.start().equals(slotStart));
    }

    /** A slot conflicts if it is closer than the buffer to any busy time (booking or held reschedule proposal). */
    private boolean overlapsExisting(Instant start, Instant end, List<BusyInterval> existing, Duration buffer) {
        for (BusyInterval busy : existing) {
            Instant blockedFrom = busy.start().minus(buffer);
            Instant blockedTo = busy.end().plus(buffer);
            if (start.isBefore(blockedTo) && end.isAfter(blockedFrom)) {
                return true;
            }
        }
        return false;
    }

    /** Time the provider cannot be booked for: a booking's own slot, or a held reschedule proposal of it. */
    record BusyInterval(String bookingId, String providerId, Instant start, Instant end) {
    }

    /**
     * Busy times from the open bookings (their own slots) and, for bookings with a pending unexpired reschedule
     * request, the proposed time as well (WP05-DEF-004). Bookings without a full slot are ignored.
     */
    private List<BusyInterval> busyIntervals(List<Booking> bookings, List<Booking> withPendingReschedule) {
        List<BusyInterval> busy = new ArrayList<>();
        if (bookings != null) {
            for (Booking booking : bookings) {
                if (booking.getSlotStart() != null && booking.getSlotEnd() != null) {
                    busy.add(new BusyInterval(booking.getId(), booking.getProviderId(),
                            booking.getSlotStart(), booking.getSlotEnd()));
                }
            }
        }
        if (withPendingReschedule != null) {
            Instant now = Instant.now(clock);
            for (Booking booking : withPendingReschedule) {
                RescheduleRequest held = booking.pendingReschedule().orElse(null);
                if (held != null && held.getProposedSlotStart() != null && held.getProposedSlotEnd() != null
                        && held.getExpiresAt() != null && held.getExpiresAt().isAfter(now)) {
                    busy.add(new BusyInterval(booking.getId(), booking.getProviderId(),
                            held.getProposedSlotStart(), held.getProposedSlotEnd()));
                }
            }
        }
        return busy;
    }

    private AvailableSlotsResponse response(String providerId, LocalDate date, int duration, int buffer,
                                            String dayStatus, List<TimeSlot> slots) {
        return new AvailableSlotsResponse(providerId, date.toString(), BUSINESS_ZONE.getId(), duration, buffer,
                dayStatus, slots);
    }

    private String local(Instant instant) {
        return HH_MM.format(instant.atZone(BUSINESS_ZONE));
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            throw badRequest("INVALID_DATE", "date is required (yyyy-MM-dd)");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw badRequest("INVALID_DATE", "date must be a valid date in yyyy-MM-dd format");
        }
    }

    private int parseDuration(String value) {
        int minutes;
        try {
            minutes = Integer.parseInt(value == null ? "" : value.trim());
        } catch (NumberFormatException e) {
            throw badRequest("INVALID_DURATION", "durationMinutes is required and must be a number");
        }
        // Any service length from WP03 is accepted and rounded up to the 15-minute grid (70 → 75).
        if (minutes < MIN_DURATION_MINUTES || !BookingDurationPolicy.isSchedulable(minutes)) {
            throw badRequest("INVALID_DURATION", "durationMinutes must be between " + MIN_DURATION_MINUTES
                    + " and " + MAX_DURATION_MINUTES);
        }
        return BookingDurationPolicy.toScheduledMinutes(minutes);
    }

    private ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }
}
