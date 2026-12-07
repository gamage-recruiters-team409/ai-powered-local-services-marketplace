package com.gamagerecruiters.marketplace.modules.adminusers.port.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.adminusers.port.UserBookingStatsPort;
import com.gamagerecruiters.marketplace.modules.adminusers.port.UserDirectoryPort;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

class BookingCollectionStatsAdapterTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final UserDirectoryPort userDirectory = mock(UserDirectoryPort.class);
    private final BookingCollectionStatsAdapter adapter =
            new BookingCollectionStatsAdapter(mongoTemplate, userDirectory, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aggregatesTotalsOutcomesCancellationsMonthsAndQueuedBookings() {
        when(mongoTemplate.count(any(Query.class), eq(Booking.class)))
                .thenReturn(5L, 3L, 1L, 1L);

        var totals = adapter.totals("prov-1", Role.PROVIDER);
        assertThat(totals).contains(new UserBookingStatsPort.BookingTotals(5L, 3L, 1L, 1L));

        Booking b1 = new Booking();
        b1.setId("b-1");
        b1.setCustomerId("cust-1");
        b1.setProviderId("prov-1");
        b1.setStatus(BookingStatus.CONFIRMED);
        b1.setSlotStart(NOW.plusSeconds(3600));
        b1.setCreatedAt(Instant.parse("2026-11-15T10:00:00Z"));
        b1.setPriceSnapshot(new BookingPriceSnapshot(
                "Plumbing fix", "cat-1", "FIXED", new BigDecimal("5000"),
                List.of(), new BigDecimal("5000"), "LKR", new BigDecimal("0.1"), 60, NOW));

        when(mongoTemplate.find(any(Query.class), eq(Booking.class))).thenReturn(List.of(b1));
        when(userDirectory.findById("cust-1")).thenReturn(Optional.of(
                new UserDirectoryPort.UserAccount("cust-1", "Nimal Perera", "n@example.com", "077",
                        Role.CUSTOMER, UserStatus.ACTIVE, true, NOW)));

        List<Instant> months = List.of(
                Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-12-01T00:00:00Z"));
        var perMonth = adapter.bookingsPerMonth("prov-1", Role.PROVIDER, months);
        assertThat(perMonth).isPresent();
        assertThat(perMonth.get()).containsExactly(
                new UserBookingStatsPort.MonthCount("2026-11", Instant.parse("2026-11-01T00:00:00Z"), 1L),
                new UserBookingStatsPort.MonthCount("2026-12", Instant.parse("2026-12-01T00:00:00Z"), 0L));

        var queued = adapter.queued("prov-1", Role.PROVIDER, 5);
        assertThat(queued).isPresent();
        assertThat(queued.get()).hasSize(1);
        assertThat(queued.get().get(0).counterpartyName()).isEqualTo("Nimal Perera");
        assertThat(queued.get().get(0).serviceTitle()).isEqualTo("Plumbing fix");
        assertThat(queued.get().get(0).amount()).isEqualByComparingTo("5000");
    }
}
