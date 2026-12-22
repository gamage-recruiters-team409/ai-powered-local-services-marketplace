package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.availability.domain.BlockReason;
import com.gamagerecruiters.marketplace.modules.availability.dto.BlockedDateResponse;
import com.gamagerecruiters.marketplace.modules.availability.dto.ProviderSchedule;
import com.gamagerecruiters.marketplace.modules.availability.dto.WeeklyHoursResponse;
import com.gamagerecruiters.marketplace.modules.availability.service.AvailabilityFacade;
import com.gamagerecruiters.marketplace.modules.booking.dto.ClosedDaysResponse;

@ExtendWith(MockitoExtension.class)
class ClosedDaysServiceTest {

    @Mock
    private AvailabilityFacade availabilityFacade;

    @InjectMocks
    private ClosedDaysService service;

    private static ProviderSchedule mondayToSaturday() {
        List<WeeklyHoursResponse> days = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            days.add(new WeeklyHoursResponse(day, day != DayOfWeek.SUNDAY, "09:00", "17:00"));
        }
        return new ProviderSchedule("prov-1", days, 15);
    }

    @Test
    @DisplayName("Sundays are days off and the blocked date is listed (December 2026)")
    void daysOffAndBlocked() {
        LocalDate from = LocalDate.parse("2026-12-01");
        LocalDate to = LocalDate.parse("2026-12-31");
        when(availabilityFacade.getSchedule("prov-1")).thenReturn(mondayToSaturday());
        when(availabilityFacade.getBlockedDates("prov-1", from, to)).thenReturn(List.of(
                new BlockedDateResponse("bd-1", "2026-12-16", BlockReason.values()[0], null, null)));

        ClosedDaysResponse result = service.getClosedDays(" prov-1 ", "2026-12-01", "2026-12-31");

        assertThat(result.daysOff()).containsExactly("2026-12-06", "2026-12-13", "2026-12-20", "2026-12-27");
        assertThat(result.blockedDates()).containsExactly("2026-12-16");
        assertThat(result.providerId()).isEqualTo("prov-1");
    }

    @Test
    @DisplayName("No saved schedule → every day is a day off")
    void noSchedule() {
        LocalDate day = LocalDate.parse("2026-12-07");
        when(availabilityFacade.getSchedule("prov-1")).thenReturn(new ProviderSchedule("prov-1", List.of(), 0));
        when(availabilityFacade.getBlockedDates("prov-1", day, day)).thenReturn(List.of());

        assertThat(service.getClosedDays("prov-1", "2026-12-07", "2026-12-07").daysOff())
                .containsExactly("2026-12-07");
    }

    @Test
    @DisplayName("Missing provider, bad dates, reversed or too long range → 400, availability not read")
    void badInput() {
        assertThatThrownBy(() -> service.getClosedDays(" ", "2026-12-01", "2026-12-31"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.getClosedDays("prov-1", "01/12/2026", "2026-12-31"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.getClosedDays("prov-1", "2026-12-31", "2026-12-01"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.getClosedDays("prov-1", "2026-12-01", "2027-03-01"))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(availabilityFacade);
    }
}
