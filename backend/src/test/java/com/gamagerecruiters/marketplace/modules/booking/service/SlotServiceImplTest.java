package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.availability.dto.ProviderSchedule;
import com.gamagerecruiters.marketplace.modules.availability.dto.WeeklyHoursResponse;
import com.gamagerecruiters.marketplace.modules.availability.service.AvailabilityFacade;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleRequest;
import com.gamagerecruiters.marketplace.modules.booking.domain.RescheduleStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.AvailableSlotsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.TimeSlot;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

@ExtendWith(MockitoExtension.class)
class SlotServiceImplTest {

    private static final String PROVIDER = "p-1";

    // Friday 2026-11-20 08:00 in Asia/Colombo
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-20T02:30:00Z"), SlotServiceImpl.BUSINESS_ZONE);

    private static final String TODAY = "2026-11-20";     // Friday
    private static final String MONDAY = "2026-11-23";
    private static final String SUNDAY = "2026-11-22";

    @Mock
    private AvailabilityFacade availabilityFacade;

    @Mock
    private BookingRepository bookingRepository;

    private SlotServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new SlotServiceImpl(availabilityFacade, bookingRepository, CLOCK);
    }

    /** Mon–Fri 09:00–17:00, weekend off, 30 minutes buffer. */
    private void givenWeekdaySchedule() {
        when(availabilityFacade.getSchedule(PROVIDER)).thenReturn(weekdaySchedule());
    }

    private static ProviderSchedule weekdaySchedule() {
        List<WeeklyHoursResponse> hours = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            boolean weekday = day.getValue() <= 5;
            hours.add(new WeeklyHoursResponse(day, weekday, weekday ? "09:00" : null, weekday ? "17:00" : null));
        }
        return new ProviderSchedule(PROVIDER, hours, 30);
    }

    private void givenNotBlocked(String date) {
        when(availabilityFacade.isDateBlocked(PROVIDER, LocalDate.parse(date))).thenReturn(false);
    }

    private void givenExistingBookings(List<Booking> bookings) {
        when(bookingRepository.findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                eq(PROVIDER), eq(SlotServiceImpl.TIME_BLOCKING_STATUSES), any(Instant.class), any(Instant.class)))
                .thenReturn(bookings);
    }

    private static Booking booking(String startUtc, String endUtc) {
        Booking booking = new Booking();
        booking.setProviderId(PROVIDER);
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setSlotStart(Instant.parse(startUtc));
        booking.setSlotEnd(Instant.parse(endUtc));
        return booking;
    }

    private static List<String> starts(AvailableSlotsResponse response) {
        return response.slots().stream().map(TimeSlot::localStart).toList();
    }

    @Test
    @DisplayName("Free working day: 60-minute slots every 30 minutes from 09:00 to 16:00 (15 slots)")
    void fullWorkingDay() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "60");

        assertThat(response.dayStatus()).isEqualTo("WORKING");
        assertThat(response.timeZone()).isEqualTo("Asia/Colombo");
        assertThat(response.bufferMinutes()).isEqualTo(30);
        assertThat(response.slots()).hasSize(15);
        assertThat(starts(response)).startsWith("09:00", "09:30").endsWith("16:00");
        TimeSlot first = response.slots().get(0);
        assertThat(first.start()).isEqualTo(Instant.parse("2026-11-23T03:30:00Z"));
        assertThat(first.end()).isEqualTo(Instant.parse("2026-11-23T04:30:00Z"));
        assertThat(first.localEnd()).isEqualTo("10:00");
    }

    @Test
    @DisplayName("Today: slots start at least 3 hours from now (08:00 → first slot 11:00)")
    void minimumNoticeToday() {
        givenWeekdaySchedule();
        givenNotBlocked(TODAY);
        givenExistingBookings(List.of());

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, TODAY, "60");

        assertThat(starts(response)).startsWith("11:00").endsWith("16:00").hasSize(11);
    }

    @Test
    @DisplayName("Existing booking 12:00–13:00 with 30 min buffer removes 11:00–13:00 starts")
    void existingBookingAndBuffer() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        // 12:00–13:00 Colombo = 06:30–07:30 UTC
        givenExistingBookings(List.of(booking("2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z")));

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "60");

        assertThat(starts(response)).contains("10:30", "13:30")
                .doesNotContain("11:00", "11:30", "12:00", "12:30", "13:00")
                .hasSize(10);
    }

    @Test
    @DisplayName("Conflict query uses all open lifecycle statuses (BookingStatus.OPEN_STATUSES)")
    void queriesOnlyTimeBlockingStatuses() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());

        service.getAvailableSlots(PROVIDER, MONDAY, "60");

        verify(bookingRepository).findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                eq(PROVIDER), eq(SlotServiceImpl.TIME_BLOCKING_STATUSES), any(Instant.class), any(Instant.class));
        assertThat(SlotServiceImpl.TIME_BLOCKING_STATUSES).containsExactlyInAnyOrder(
                BookingStatus.PENDING_PROVIDER, BookingStatus.AWAITING_PAYMENT,
                BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS,
                BookingStatus.COMPLETION_PENDING, BookingStatus.DISPUTED);
        assertThat(SlotServiceImpl.TIME_BLOCKING_STATUSES).isEqualTo(BookingStatus.OPEN_STATUSES);
    }

    /** Repository stub that behaves like the real query: returns only bookings whose status is in the queried set. */
    private void givenStoredBookingsFilteredByStatus(List<Booking> stored) {
        when(bookingRepository.findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                eq(PROVIDER), any(), any(Instant.class), any(Instant.class)))
                .thenAnswer(invocation -> {
                    java.util.Collection<BookingStatus> statuses = invocation.getArgument(1);
                    return stored.stream().filter(b -> statuses.contains(b.getStatus())).toList();
                });
    }

    @ParameterizedTest(name = "{0} booking 12:00–13:00 still blocks 11:00–13:00 starts")
    @EnumSource(value = BookingStatus.class, names = {"COMPLETION_PENDING", "DISPUTED"})
    @DisplayName("Regression: unresolved COMPLETION_PENDING / DISPUTED bookings keep their reserved time")
    void unresolvedStatusesKeepReservedTime(BookingStatus status) {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        Booking unresolved = booking("2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z");
        unresolved.setStatus(status);
        givenStoredBookingsFilteredByStatus(List.of(unresolved));

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "60");

        assertThat(starts(response)).doesNotContain("11:00", "11:30", "12:00", "12:30", "13:00")
                .contains("10:30", "13:30")
                .hasSize(10);
    }

    @ParameterizedTest(name = "{0} booking 12:00–13:00 releases the time")
    @EnumSource(value = BookingStatus.class, names = {"DECLINED", "EXPIRED", "CANCELLED_BY_CUSTOMER",
            "CANCELLED_BY_PROVIDER", "COMPLETED", "REFUNDED", "PARTIALLY_REFUNDED"})
    @DisplayName("Final / resolved bookings release the provider's time")
    void finalStatusesReleaseTime(BookingStatus status) {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        Booking finished = booking("2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z");
        finished.setStatus(status);
        givenStoredBookingsFilteredByStatus(List.of(finished));

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "60");

        assertThat(starts(response)).contains("11:00", "12:00", "13:00").hasSize(15);
    }

    @Test
    @DisplayName("Day off: DAY_OFF with no slots and no booking query")
    void dayOff() {
        givenWeekdaySchedule();
        givenNotBlocked(SUNDAY);

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, SUNDAY, "60");

        assertThat(response.dayStatus()).isEqualTo("DAY_OFF");
        assertThat(response.slots()).isEmpty();
        verifyNoInteractions(bookingRepository);
    }

    @Test
    @DisplayName("Blocked date: BLOCKED with no slots")
    void blockedDate() {
        givenWeekdaySchedule();
        when(availabilityFacade.isDateBlocked(PROVIDER, LocalDate.parse(MONDAY))).thenReturn(true);

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "60");

        assertThat(response.dayStatus()).isEqualTo("BLOCKED");
        assertThat(response.slots()).isEmpty();
        verifyNoInteractions(bookingRepository);
    }

    @Test
    @DisplayName("An 8-hour service fits exactly once in a 09:00–17:00 day; slots never pass the end of work")
    void slotMustEndBeforeWorkEnds() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "480");

        assertThat(starts(response)).containsExactly("09:00");
        assertThat(response.slots().get(0).localEnd()).isEqualTo("17:00");
    }

    @Test
    @DisplayName("isSlotAvailable: true for an offered slot start, false for an off-grid start")
    void isSlotAvailableReChecksTheSlot() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());

        // 09:00 Colombo on Monday = 03:30 UTC
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T03:30:00Z"), 60)).isTrue();
        // 09:15 is not on the 30-minute grid
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T03:45:00Z"), 60)).isFalse();
    }

    @Test
    @DisplayName("isSlotAvailable: false when an existing booking (plus buffer) overlaps")
    void isSlotAvailableFalseWhenTaken() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of(booking("2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z")));

        // 12:00 Colombo = 06:30 UTC, already booked
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T06:30:00Z"), 60)).isFalse();
    }

    @Test
    @DisplayName("Reschedule: the booking being moved does not block its own time; other bookings still do")
    void excludedBookingDoesNotBlockItself() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        Booking self = booking("2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z");
        self.setId("b-self");
        givenExistingBookings(List.of(self));

        assertThat(starts(service.getAvailableSlots(PROVIDER, MONDAY, "60"))).doesNotContain("12:00");
        assertThat(starts(service.getAvailableSlots(PROVIDER, MONDAY, "60", "b-self"))).contains("12:00", "11:30");
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T06:30:00Z"), 60, "b-self")).isTrue();
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T06:30:00Z"), 60, "b-other")).isFalse();
    }

    // ---------- WP05-DEF-004: a pending reschedule's proposed time is held ----------

    private void givenPendingReschedules(List<Booking> bookings) {
        when(bookingRepository.findWithPendingRescheduleInRange(any(), eq(SlotServiceImpl.TIME_BLOCKING_STATUSES),
                any(Instant.class), any(Instant.class), any(Instant.class))).thenReturn(bookings);
    }

    /** A CONFIRMED booking on Tuesday 09:00–10:00 with a PENDING request to move to [proposedStart, proposedEnd). */
    private static Booking withPendingProposal(String id, String proposedStartUtc, String proposedEndUtc,
                                               String expiresAtUtc) {
        Booking moving = booking("2026-11-24T03:30:00Z", "2026-11-24T04:30:00Z");
        moving.setId(id);
        RescheduleRequest request = new RescheduleRequest();
        request.setId("r-1");
        request.setStatus(RescheduleStatus.PENDING);
        request.setProposedSlotStart(Instant.parse(proposedStartUtc));
        request.setProposedSlotEnd(Instant.parse(proposedEndUtc));
        request.setExpiresAt(Instant.parse(expiresAtUtc));
        moving.setRescheduleRequests(new ArrayList<>(List.of(request)));
        return moving;
    }

    @Test
    @DisplayName("DEF-004: a pending reschedule proposal (Mon 12:00–13:00) is held like a booking, with the buffer")
    void pendingRescheduleProposalIsHeld() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());
        givenPendingReschedules(List.of(withPendingProposal("b-moving",
                "2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z", "2026-11-21T00:00:00Z")));

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "60");

        assertThat(starts(response)).contains("10:30", "13:30")
                .doesNotContain("11:00", "11:30", "12:00", "12:30", "13:00")
                .hasSize(10);
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T06:30:00Z"), 60)).isFalse();
        verify(bookingRepository, org.mockito.Mockito.atLeastOnce()).findWithPendingRescheduleInRange(
                eq(List.of(PROVIDER)), eq(SlotServiceImpl.TIME_BLOCKING_STATUSES), any(Instant.class),
                any(Instant.class), eq(Instant.now(CLOCK)));
    }

    @Test
    @DisplayName("DEF-004: an expired proposal is not held, even before the expiry job has marked it")
    void expiredRescheduleProposalIsNotHeld() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());
        givenPendingReschedules(List.of(withPendingProposal("b-moving",
                "2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z", "2026-11-20T02:00:00Z")));

        assertThat(service.getAvailableSlots(PROVIDER, MONDAY, "60").slots()).hasSize(15);
    }

    @Test
    @DisplayName("DEF-004: the booking being moved is not blocked by its own proposal (approval re-check)")
    void ownProposalDoesNotBlockItsBooking() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());
        givenPendingReschedules(List.of(withPendingProposal("b-moving",
                "2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z", "2026-11-21T00:00:00Z")));

        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T06:30:00Z"), 60, "b-moving")).isTrue();
        assertThat(service.isSlotAvailable(PROVIDER, Instant.parse("2026-11-23T06:30:00Z"), 60, "b-other")).isFalse();
    }

    @Test
    @DisplayName("DEF-004: a request that is no longer PENDING (e.g. rejected) holds nothing")
    void resolvedRequestIsNotHeld() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());
        Booking moving = withPendingProposal("b-moving",
                "2026-11-23T06:30:00Z", "2026-11-23T07:30:00Z", "2026-11-21T00:00:00Z");
        moving.getRescheduleRequests().get(0).setStatus(RescheduleStatus.REJECTED);
        givenPendingReschedules(List.of(moving));

        assertThat(service.getAvailableSlots(PROVIDER, MONDAY, "60").slots()).hasSize(15);
    }

    @Test
    @DisplayName("DEF-004: next-available search also skips a held proposal")
    void nextAvailableSkipsHeldProposal() {
        when(availabilityFacade.getSchedules(Set.of(PROVIDER))).thenReturn(Map.of(PROVIDER, weekdaySchedule()));
        when(availabilityFacade.getBlockedDates(eq(Set.of(PROVIDER)), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(Map.of());
        when(bookingRepository.findOpenBookingsForProvidersInRange(any(), any(), any(Instant.class),
                any(Instant.class))).thenReturn(List.of());
        // Today (Fri) from 11:00 is the first free time; hold today's whole afternoon 11:00–17:00 by a proposal.
        givenPendingReschedules(List.of(withPendingProposal("b-moving",
                "2026-11-20T05:30:00Z", "2026-11-20T11:30:00Z", "2026-11-21T00:00:00Z")));

        SlotService.NextAvailableQuery query = new SlotService.NextAvailableQuery(PROVIDER, 60);
        Map<SlotService.NextAvailableQuery, Instant> next = service.findNextAvailableStarts(List.of(query), 7);

        // Friday is fully held, the weekend is off, so Monday 09:00 (03:30Z) is next.
        assertThat(next).containsEntry(query, Instant.parse("2026-11-23T03:30:00Z"));
    }

    @ParameterizedTest(name = "providerId={0}, date={1}, duration={2} → 400 {3}")
    @CsvSource({
            "'', 2026-11-23, 60, INVALID_PROVIDER",
            "p-1, '', 60, INVALID_DATE",
            "p-1, 23-11-2026, 60, INVALID_DATE",
            "p-1, 2026-11-19, 60, INVALID_DATE",
            "p-1, 2027-11-21, 60, INVALID_DATE",
            "p-1, 2026-11-23, '', INVALID_DURATION",
            "p-1, 2026-11-23, abc, INVALID_DURATION",
            "p-1, 2026-11-23, 0, INVALID_DURATION",
            "p-1, 2026-11-23, -15, INVALID_DURATION",
            "p-1, 2026-11-23, 481, INVALID_DURATION",
            "p-1, 2026-11-23, 495, INVALID_DURATION",
            "p-1, 2026-11-23, 2147483647, INVALID_DURATION",
            "p-1, 2026-11-23, 2147483634, INVALID_DURATION",
            "p-1, 2026-11-23, 2147483648, INVALID_DURATION"
    })
    void invalidInput(String providerId, String date, String duration, String code) {
        assertThatThrownBy(() -> service.getAvailableSlots(providerId, date, duration))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode()).isEqualTo(code));
        verify(availabilityFacade, never()).getSchedule(anyString());
        verifyNoInteractions(bookingRepository);
    }

    @Test
    @DisplayName("WP03 duration not on the 15-minute grid (60 + 10 = 70) → slots for 75 minutes, not 400")
    void nonAlignedDurationRoundedUp() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());

        AvailableSlotsResponse response = service.getAvailableSlots(PROVIDER, MONDAY, "70");

        assertThat(response.durationMinutes()).isEqualTo(75);
        assertThat(response.slots().get(0).localEnd()).isEqualTo("10:15");
        assertThat(starts(response)).startsWith("09:00").endsWith("15:30");
    }

    @Test
    @DisplayName("480 minutes (one working day) is still allowed")
    void maxDurationAllowed() {
        givenWeekdaySchedule();
        givenNotBlocked(MONDAY);
        givenExistingBookings(List.of());

        assertThat(service.getAvailableSlots(PROVIDER, MONDAY, "480").durationMinutes()).isEqualTo(480);
    }

    @Test
    @DisplayName("Batch next-available loads schedules, blocked dates and bookings once")
    void batchNextAvailableLoadsEnrichmentInBulk() {
        LocalDate today = LocalDate.parse(TODAY);
        LocalDate last = today.plusDays(6);
        when(availabilityFacade.getSchedules(Set.of(PROVIDER)))
                .thenReturn(Map.of(PROVIDER, weekdaySchedule()));
        when(availabilityFacade.getBlockedDates(Set.of(PROVIDER), today, last)).thenReturn(Map.of());
        when(bookingRepository.findOpenBookingsForProvidersInRange(
                eq(Set.of(PROVIDER)), eq(SlotServiceImpl.TIME_BLOCKING_STATUSES), any(Instant.class),
                any(Instant.class))).thenReturn(List.of());

        SlotService.NextAvailableQuery query = new SlotService.NextAvailableQuery(PROVIDER, 60);
        Map<SlotService.NextAvailableQuery, Instant> starts = service.findNextAvailableStarts(List.of(query), 7);

        // Friday 08:00 now + 3 h notice → 11:00 Colombo (05:30 UTC).
        assertThat(starts).containsEntry(query, Instant.parse("2026-11-20T05:30:00Z"));
        verify(availabilityFacade).getSchedules(Set.of(PROVIDER));
        verify(availabilityFacade).getBlockedDates(Set.of(PROVIDER), today, last);
        verify(availabilityFacade, never()).getSchedule(anyString());
        verify(availabilityFacade, never()).isDateBlocked(anyString(), any());
        verify(bookingRepository, never()).findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
                anyString(), any(), any(Instant.class), any(Instant.class));
    }

    @Test
    @DisplayName("Batch next-available skips blocked and non-working days")
    void batchNextAvailableSkipsUnavailableDays() {
        LocalDate today = LocalDate.parse(TODAY);
        LocalDate last = today.plusDays(6);
        when(availabilityFacade.getSchedules(Set.of(PROVIDER)))
                .thenReturn(Map.of(PROVIDER, weekdaySchedule()));
        when(availabilityFacade.getBlockedDates(Set.of(PROVIDER), today, last))
                .thenReturn(Map.of(PROVIDER, Set.of(today, LocalDate.parse(MONDAY))));
        when(bookingRepository.findOpenBookingsForProvidersInRange(
                eq(Set.of(PROVIDER)), eq(SlotServiceImpl.TIME_BLOCKING_STATUSES), any(Instant.class),
                any(Instant.class))).thenReturn(List.of());

        SlotService.NextAvailableQuery query = new SlotService.NextAvailableQuery(PROVIDER, 60);
        Map<SlotService.NextAvailableQuery, Instant> starts = service.findNextAvailableStarts(List.of(query), 7);

        // Friday blocked, weekend off, Monday blocked → Tuesday 09:00 Colombo (03:30 UTC).
        assertThat(starts).containsEntry(query, Instant.parse("2026-11-24T03:30:00Z"));
    }
}
