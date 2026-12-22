package com.gamagerecruiters.marketplace.modules.availability.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.availability.domain.BlockedDate;
import com.gamagerecruiters.marketplace.modules.availability.dto.AvailabilityResponse;
import com.gamagerecruiters.marketplace.modules.availability.dto.ProviderSchedule;
import com.gamagerecruiters.marketplace.modules.availability.dto.WeeklyHoursResponse;
import com.gamagerecruiters.marketplace.modules.availability.repository.BlockedDateRepository;

@ExtendWith(MockitoExtension.class)
class AvailabilityFacadeImplTest {

    @Mock
    private AvailabilityService availabilityService;

    @Mock
    private BlockedDateRepository blockedDateRepository;

    private AvailabilityFacadeImpl facade;

    @BeforeEach
    void setUp() {
        facade = new AvailabilityFacadeImpl(availabilityService, blockedDateRepository);
    }

    @Test
    @DisplayName("getSchedule returns weekly hours and buffer from the availability service")
    void getSchedule() {
        List<WeeklyHoursResponse> hours = List.of(new WeeklyHoursResponse(DayOfWeek.MONDAY, true, "09:00", "17:00"));
        when(availabilityService.getAvailability("p-1")).thenReturn(new AvailabilityResponse("p-1", hours, 45, null));

        assertThat(facade.getSchedule("p-1")).isEqualTo(new ProviderSchedule("p-1", hours, 45));
    }

    @Test
    @DisplayName("isDateBlocked checks the provider's blocked date as yyyy-MM-dd")
    void isDateBlocked() {
        when(blockedDateRepository.existsByProviderIdAndDate("p-1", "2026-11-20")).thenReturn(true);

        assertThat(facade.isDateBlocked("p-1", LocalDate.parse("2026-11-20"))).isTrue();
    }

    // ---------- batch methods used by search enrichment and next-available (coverage, Phase 05 QA) ----------

    private static BlockedDate blocked(String providerId, String date) {
        BlockedDate blockedDate = new BlockedDate();
        blockedDate.setProviderId(providerId);
        blockedDate.setDate(date);
        return blockedDate;
    }

    @Test
    @DisplayName("getSchedules: maps every provider's availability to a schedule, in the service's order")
    void getSchedulesMapsEachProvider() {
        List<WeeklyHoursResponse> h1 = List.of(new WeeklyHoursResponse(DayOfWeek.MONDAY, true, "09:00", "17:00"));
        List<WeeklyHoursResponse> h2 = List.of(new WeeklyHoursResponse(DayOfWeek.TUESDAY, true, "08:00", "12:00"));
        Map<String, AvailabilityResponse> stored = new LinkedHashMap<>();
        stored.put("p-1", new AvailabilityResponse("p-1", h1, 30, null));
        stored.put("p-2", new AvailabilityResponse("p-2", h2, 0, null));
        when(availabilityService.getAvailabilities(List.of("p-1", "p-2"))).thenReturn(stored);

        Map<String, ProviderSchedule> schedules = facade.getSchedules(List.of("p-1", "p-2"));

        assertThat(schedules).containsExactly(
                Map.entry("p-1", new ProviderSchedule("p-1", h1, 30)),
                Map.entry("p-2", new ProviderSchedule("p-2", h2, 0)));
    }

    @Test
    @DisplayName("getSchedules: null or empty provider list → empty map, no service call")
    void getSchedulesEmptyInput() {
        assertThat(facade.getSchedules(null)).isEmpty();
        assertThat(facade.getSchedules(List.of())).isEmpty();
        verifyNoInteractions(availabilityService);
    }

    @Test
    @DisplayName("getBlockedDates (batch): groups dates per provider; ids trimmed, blank ids dropped")
    void getBlockedDatesGroupsPerProvider() {
        LocalDate from = LocalDate.parse("2026-12-01");
        LocalDate to = LocalDate.parse("2026-12-31");
        when(blockedDateRepository.findInRange(Set.of("p-1", "p-2"), "2026-12-01", "2026-12-31")).thenReturn(List.of(
                blocked("p-1", "2026-12-05"), blocked("p-1", "2026-12-20"), blocked("p-2", "2026-12-24")));

        Map<String, Set<LocalDate>> result = facade.getBlockedDates(Arrays.asList(" p-1 ", "p-2", "", null), from, to);

        assertThat(result).containsOnlyKeys("p-1", "p-2");
        assertThat(result.get("p-1")).containsExactly(LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-20"));
        assertThat(result.get("p-2")).containsExactly(LocalDate.parse("2026-12-24"));
    }

    @Test
    @DisplayName("getBlockedDates (batch): rows without provider or date, and malformed dates, are skipped")
    void getBlockedDatesSkipsBadRows() {
        LocalDate from = LocalDate.parse("2026-12-01");
        LocalDate to = LocalDate.parse("2026-12-31");
        when(blockedDateRepository.findInRange(Set.of("p-1"), "2026-12-01", "2026-12-31")).thenReturn(List.of(
                blocked(null, "2026-12-05"), blocked("p-1", null), blocked("p-1", "not-a-date"),
                blocked("p-1", "2026-12-10")));

        Map<String, Set<LocalDate>> result = facade.getBlockedDates(List.of("p-1"), from, to);

        assertThat(result).containsExactly(Map.entry("p-1", Set.of(LocalDate.parse("2026-12-10"))));
    }

    @Test
    @DisplayName("getBlockedDates (batch): null/empty ids, only blank ids, or a missing date → empty map, no query")
    void getBlockedDatesEmptyInputs() {
        LocalDate day = LocalDate.parse("2026-12-01");
        assertThat(facade.getBlockedDates((java.util.Collection<String>) null, day, day)).isEmpty();
        assertThat(facade.getBlockedDates(List.of(), day, day)).isEmpty();
        assertThat(facade.getBlockedDates(Arrays.asList(" ", null), day, day)).isEmpty();
        assertThat(facade.getBlockedDates(List.of("p-1"), null, day)).isEmpty();
        assertThat(facade.getBlockedDates(List.of("p-1"), day, null)).isEmpty();
        verifyNoInteractions(blockedDateRepository);
    }
}
