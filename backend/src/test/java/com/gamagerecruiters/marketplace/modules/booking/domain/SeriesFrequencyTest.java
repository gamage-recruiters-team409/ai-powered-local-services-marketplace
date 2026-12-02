package com.gamagerecruiters.marketplace.modules.booking.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SeriesFrequencyTest {

    private static final LocalDate THU_23_OCT = LocalDate.of(2026, 10, 23);

    @Test
    @DisplayName("Weekly and every 2 weeks: 7 / 14 days apart, counted from the first visit")
    void weeks() {
        assertThat(SeriesFrequency.WEEKLY.dateOf(THU_23_OCT, 0)).isEqualTo(THU_23_OCT);
        assertThat(SeriesFrequency.WEEKLY.dateOf(THU_23_OCT, 2)).isEqualTo(LocalDate.of(2026, 11, 6));
        assertThat(SeriesFrequency.EVERY_2_WEEKS.dateOf(THU_23_OCT, 3)).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    @DisplayName("Monthly: same day of the month; a shorter month uses its last day, then back to the 31st")
    void monthly() {
        LocalDate jan31 = LocalDate.of(2027, 1, 31);

        assertThat(SeriesFrequency.MONTHLY.dateOf(THU_23_OCT, 1)).isEqualTo(LocalDate.of(2026, 11, 23));
        assertThat(SeriesFrequency.MONTHLY.dateOf(jan31, 1)).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(SeriesFrequency.MONTHLY.dateOf(jan31, 2)).isEqualTo(LocalDate.of(2027, 3, 31));
    }
}
