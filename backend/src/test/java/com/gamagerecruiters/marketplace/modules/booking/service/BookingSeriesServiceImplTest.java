package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionOperations;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingDeclineReason;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingSeries;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingAddressRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CreateSeriesRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.DeclineBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDecisionResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.PriceSnapshotResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

@ExtendWith(MockitoExtension.class)
class BookingSeriesServiceImplTest {

    // Friday 2026-11-20 08:00 Colombo
    private static final Instant NOW = Instant.parse("2026-11-20T02:30:00Z");
    // Monday 2026-11-23 09:00 Colombo
    private static final Instant FIRST = Instant.parse("2026-11-23T03:30:00Z");
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private ListingService listingService;

    @Mock
    private ProviderVerificationFacade providerVerification;

    @Mock
    private SlotService slotService;

    @Mock
    private ProviderBookingGuard providerBookingGuard;

    @Mock
    private BookingReferenceGenerator referenceGenerator;

    @Mock
    private BookingNotifier notifier;

    @Mock
    private CancellationTracker cancellationTracker;

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private CustomerBookingGuard customerBookingGuard;

    private BookingSeriesServiceImpl service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        BookingRequestServiceImpl requestService = new BookingRequestServiceImpl(bookingRepository, listingService,
                providerVerification, slotService, providerBookingGuard, referenceGenerator,
                TransactionOperations.withoutTransaction(), notifier, cancellationTracker,
                new CancellationPolicy(30, 3, 5, 7, 1), customerBookingGuard, true, clock, 0);
        service = new BookingSeriesServiceImpl(requestService, bookingRepository, mongoTemplate, slotService,
                providerBookingGuard, referenceGenerator, providerVerification, new BookingPaymentPolicy(1440, 15),
                new SeriesPolicy(8, 3), notifier, cancellationTracker, new CancellationPolicy(30, 3, 5, 7, 1), clock);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private void givenBookableListing() {
        when(listingService.getListingPriceSnapshot("listing-1", List.of())).thenReturn(new PriceSnapshotResponse(
                "listing-1", PROVIDER, "cat-1", "Home Cleaning", PricingModel.FIXED, new BigDecimal("5000.00"), 60,
                new BigDecimal("0.10"), List.of(), new BigDecimal("5000.00"), 60, NOW));
        when(providerVerification.isApprovedProvider(PROVIDER)).thenReturn(true);
    }

    private static List<Instant> weekly(int visits) {
        List<Instant> starts = new ArrayList<>();
        for (int i = 0; i < visits; i++) {
            starts.add(FIRST.plus(Duration.ofDays(7L * i)));
        }
        return starts;
    }

    private static CreateSeriesRequest create(List<Instant> starts) {
        return new CreateSeriesRequest(PROVIDER, "listing-1", List.of(), SeriesFrequency.WEEKLY, starts,
                new BookingAddressRequest("12 Temple Road", null, "Nugegoda", "Colombo", "10250"), "Gate code");
    }

    private void givenInsertsWork() {
        when(mongoTemplate.insert(any(BookingSeries.class))).thenAnswer(inv -> {
            BookingSeries s = inv.getArgument(0);
            s.setId("series-1");
            return s;
        });
        AtomicInteger ids = new AtomicInteger();
        when(bookingRepository.insert(any(Booking.class))).thenAnswer(inv -> {
            Booking b = inv.getArgument(0);
            b.setId("b-" + ids.incrementAndGet());
            return b;
        });
        when(referenceGenerator.nextSeries(NOW)).thenReturn("SR-20261120-ABCDEF");
        when(referenceGenerator.next(NOW)).thenReturn("BK-1", "BK-2", "BK-3", "BK-4", "BK-5", "BK-6", "BK-7", "BK-8");
    }

    private static void assertCode(Throwable e, String code) {
        assertThat(((ApiException) e).getErrorCode()).isEqualTo(code);
    }

    // ---------- preview ----------

    @Test
    @DisplayName("Preview weekly x4: dates 7 days apart, each slot checked, unavailable ones marked, nothing saved")
    void previewWeekly() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        givenBookableListing();
        when(slotService.isSlotAvailable(eq(PROVIDER), any(Instant.class), eq(60))).thenReturn(true, true, false, true);

        SeriesPreviewResponse preview = service.preview(new SeriesPreviewRequest(PROVIDER, "listing-1", List.of(),
                FIRST, SeriesFrequency.WEEKLY, 4));

        assertThat(preview.visits()).extracting(SeriesPreviewResponse.Visit::slotStart)
                .containsExactlyElementsOf(weekly(4));
        assertThat(preview.visits()).extracting(SeriesPreviewResponse.Visit::localDate)
                .containsExactly("2026-11-23", "2026-11-30", "2026-12-07", "2026-12-14");
        assertThat(preview.visits().get(0).localStart()).isEqualTo("09:00");
        assertThat(preview.visits().get(0).localEnd()).isEqualTo("10:00");
        assertThat(preview.visits()).extracting(SeriesPreviewResponse.Visit::available)
                .containsExactly(true, true, false, true);
        assertThat(preview.availableCount()).isEqualTo(3);
        assertThat(preview.pricePerVisit()).isEqualByComparingTo("5000.00");
        verifyNoInteractions(mongoTemplate, providerBookingGuard);
        verify(bookingRepository, never()).insert(any(Booking.class));
    }

    @Test
    @DisplayName("Preview monthly x5 does not fit in 3 months → 400 SERIES_TOO_LONG; 1 or 9 visits → 400 INVALID_VISIT_COUNT")
    void previewLimits() {
        loginAs(CUSTOMER, Role.CUSTOMER);

        assertThatThrownBy(() -> service.preview(new SeriesPreviewRequest(PROVIDER, "listing-1", List.of(), FIRST,
                SeriesFrequency.MONTHLY, 5))).satisfies(e -> assertCode(e, "SERIES_TOO_LONG"));
        assertThatThrownBy(() -> service.preview(new SeriesPreviewRequest(PROVIDER, "listing-1", List.of(), FIRST,
                SeriesFrequency.WEEKLY, 1))).satisfies(e -> assertCode(e, "INVALID_VISIT_COUNT"));
        assertThatThrownBy(() -> service.preview(new SeriesPreviewRequest(PROVIDER, "listing-1", List.of(), FIRST,
                SeriesFrequency.WEEKLY, 9))).satisfies(e -> assertCode(e, "INVALID_VISIT_COUNT"));
        verifyNoInteractions(listingService, slotService);
    }

    // ---------- create ----------

    @Test
    @DisplayName("Create 3 visits: guard claimed before slot checks; 1 series + 3 PENDING bookings with seriesId, one deadline, one notification")
    void createSeries() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        givenBookableListing();
        givenInsertsWork();
        when(slotService.isSlotAvailable(eq(PROVIDER), any(Instant.class), eq(60))).thenReturn(true);

        SeriesResponse response = service.create(create(weekly(3)));

        assertThat(response.seriesId()).isEqualTo("series-1");
        assertThat(response.ref()).isEqualTo("SR-20261120-ABCDEF");
        assertThat(response.visits()).hasSize(3);
        assertThat(response.visits()).extracting(v -> v.status()).containsOnly(BookingStatus.PENDING_PROVIDER);
        // C-02 deadline of the FIRST visit (12 h after the request) for every visit.
        Instant deadline = NOW.plus(Duration.ofHours(12));
        assertThat(response.responseDeadline()).isEqualTo(deadline);
        assertThat(response.visits()).extracting(v -> v.responseDeadline()).containsOnly(deadline);

        InOrder order = inOrder(providerBookingGuard, slotService, mongoTemplate, bookingRepository);
        order.verify(providerBookingGuard).ensureExists(PROVIDER, NOW);
        order.verify(providerBookingGuard).claim(PROVIDER, NOW);
        order.verify(slotService, times(3)).isSlotAvailable(eq(PROVIDER), any(Instant.class), eq(60));
        order.verify(mongoTemplate).insert(any(BookingSeries.class));
        order.verify(bookingRepository, times(3)).insert(org.mockito.ArgumentMatchers.<Booking>argThat(b ->
                "series-1".equals(b.getSeriesId()) && deadline.equals(b.getResponseDeadline())
                        && b.getPriceSnapshot() != null));
        verify(notifier, times(1)).requestReceived(any(Booking.class));
    }

    @Test
    @DisplayName("Series: only the first visit carries the WP06 chat link (one chat per series), saved with it; tried after commit")
    void seriesConversationLinkOnFirstVisitOnly() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        givenBookableListing();
        when(mongoTemplate.insert(any(BookingSeries.class))).thenAnswer(inv -> {
            BookingSeries series = inv.getArgument(0);
            series.setId("series-1");
            return series;
        });
        when(referenceGenerator.nextSeries(NOW)).thenReturn("SR-20261120-ABCDEF");
        when(referenceGenerator.next(NOW)).thenReturn("BK-1", "BK-2", "BK-3");
        when(slotService.isSlotAvailable(eq(PROVIDER), any(Instant.class), eq(60))).thenReturn(true);
        java.util.List<Booking> inserted = new java.util.ArrayList<>();
        when(bookingRepository.insert(any(Booking.class))).thenAnswer(inv -> {
            Booking b = inv.getArgument(0);
            b.setId("b-" + (inserted.size() + 1));
            inserted.add(b);
            return b;
        });

        service.create(create(weekly(3)));

        assertThat(inserted).extracting(Booking::getConversationLinkPending).containsExactly(true, null, null);
        assertThat(inserted.get(0).getConversationSyncNextAttemptAt()).isEqualTo(NOW);
        assertThat(inserted.get(1).getConversationSyncNextAttemptAt()).isNull();
        verify(notifier).bookingCreated(inserted.get(0));
    }

    @Test
    @DisplayName("One visit's slot was taken meanwhile → 409 SERIES_SLOT_UNAVAILABLE naming it; nothing saved, no notification")
    void createAllOrNothing() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        givenBookableListing();
        when(slotService.isSlotAvailable(eq(PROVIDER), any(Instant.class), eq(60))).thenReturn(true, false);

        assertThatThrownBy(() -> service.create(create(weekly(3))))
                .satisfies(e -> {
                    assertCode(e, "SERIES_SLOT_UNAVAILABLE");
                    assertThat(e.getMessage()).contains("Visit 2").contains("Mon 30 Nov 09:00");
                });
        verifyNoInteractions(mongoTemplate, notifier);
        verify(bookingRepository, never()).insert(any(Booking.class));
    }

    @Test
    @DisplayName("Visit list rules: two on one day, beyond 3 months, 1 visit → 400, nothing checked or saved")
    void createValidation() {
        loginAs(CUSTOMER, Role.CUSTOMER);

        assertThatThrownBy(() -> service.create(create(List.of(FIRST, FIRST.plus(Duration.ofHours(3))))))
                .satisfies(e -> assertCode(e, "DUPLICATE_VISIT_DAY"));
        assertThatThrownBy(() -> service.create(create(List.of(FIRST, FIRST.plus(Duration.ofDays(100))))))
                .satisfies(e -> assertCode(e, "SERIES_TOO_LONG"));
        assertThatThrownBy(() -> service.create(create(List.of(FIRST))))
                .satisfies(e -> assertCode(e, "INVALID_VISIT_COUNT"));
        verifyNoInteractions(listingService, slotService, providerBookingGuard, mongoTemplate);
    }

    @Test
    @DisplayName("Visits sent out of order are sorted; the first visit is the earliest")
    void createSortsVisits() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        givenBookableListing();
        givenInsertsWork();
        when(slotService.isSlotAvailable(eq(PROVIDER), any(Instant.class), eq(60))).thenReturn(true);

        SeriesResponse response = service.create(create(List.of(weekly(3).get(2), weekly(3).get(0), weekly(3).get(1))));

        assertThat(response.firstSlotStart()).isEqualTo(FIRST);
        assertThat(response.visits()).extracting(v -> v.slotStart()).containsExactlyElementsOf(weekly(3));
    }

    @Test
    @DisplayName("F1: series limit re-checked INSIDE the transaction after the customer guard; reached meanwhile → 409, nothing saved")
    void seriesLimitCheckedInsideTransaction() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        givenBookableListing();
        when(cancellationTracker.customerRestrictedUntil(CUSTOMER, NOW)).thenReturn(java.util.Optional.empty(),
                java.util.Optional.of(NOW.plus(Duration.ofDays(3))));
        when(bookingRepository.countByCustomerIdAndStatus(CUSTOMER, BookingStatus.PENDING_PROVIDER)).thenReturn(0L);

        assertThatThrownBy(() -> service.create(create(weekly(2))))
                .satisfies(e -> assertCode(e, "BOOKING_LIMIT_REACHED"));
        InOrder order = inOrder(customerBookingGuard, providerBookingGuard);
        order.verify(customerBookingGuard).ensureExists(CUSTOMER, NOW);
        order.verify(providerBookingGuard).claim(PROVIDER, NOW);
        order.verify(customerBookingGuard).claim(CUSTOMER, NOW);
        verifyNoInteractions(mongoTemplate);
        verify(bookingRepository, never()).insert(any(Booking.class));
    }

    @Test
    @DisplayName("Restricted customer (cancellation limit): the series counts every visit → 409 BOOKING_LIMIT_REACHED")
    void createRestricted() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        when(cancellationTracker.customerRestrictedUntil(CUSTOMER, NOW))
                .thenReturn(java.util.Optional.of(NOW.plus(Duration.ofDays(3))));
        when(bookingRepository.countByCustomerIdAndStatus(CUSTOMER, BookingStatus.PENDING_PROVIDER)).thenReturn(0L);

        assertThatThrownBy(() -> service.create(create(weekly(2))))
                .satisfies(e -> assertCode(e, "BOOKING_LIMIT_REACHED"));
        verifyNoInteractions(mongoTemplate, providerBookingGuard);
    }

    // ---------- provider decision ----------

    private BookingSeries storedSeries() {
        BookingSeries series = new BookingSeries();
        series.setId("series-1");
        series.setRef("SR-1");
        series.setCustomerId(CUSTOMER);
        series.setProviderId(PROVIDER);
        when(mongoTemplate.findById("series-1", BookingSeries.class)).thenReturn(series);
        return series;
    }

    private List<Booking> pendingVisits(Instant... starts) {
        List<Booking> visits = new ArrayList<>();
        int i = 0;
        for (Instant start : starts) {
            Booking b = new Booking();
            b.setId("b-" + (++i));
            b.setSeriesId("series-1");
            b.setCustomerId(CUSTOMER);
            b.setProviderId(PROVIDER);
            b.setStatus(BookingStatus.PENDING_PROVIDER);
            b.setSlotStart(start);
            b.setResponseDeadline(NOW.plus(Duration.ofHours(2)));
            visits.add(b);
        }
        when(mongoTemplate.find(any(Query.class), eq(Booking.class))).thenReturn(new ArrayList<>(visits));
        return visits;
    }

    @Test
    @DisplayName("Accept: every pending visit → AWAITING_PAYMENT with ONE deadline (24 h), one notification")
    void acceptSeries() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedSeries();
        List<Booking> visits = pendingVisits(FIRST.plus(Duration.ofDays(7)), FIRST);
        when(providerVerification.isApprovedProvider(PROVIDER)).thenReturn(true);
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

        SeriesDecisionResponse response = service.accept("series-1");

        assertThat(response.status()).isEqualTo(BookingStatus.AWAITING_PAYMENT);
        assertThat(response.paymentDueAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
        assertThat(visits).allSatisfy(b -> {
            assertThat(b.getStatus()).isEqualTo(BookingStatus.AWAITING_PAYMENT);
            assertThat(b.getPaymentDueAt()).isEqualTo(response.paymentDueAt());
            assertThat(b.getAcceptedAt()).isEqualTo(NOW);
        });
        // Earliest visit first.
        assertThat(response.bookingIds()).containsExactly("b-2", "b-1");
        verify(notifier, times(1)).accepted(any(Booking.class));
    }

    @Test
    @DisplayName("Accept when the first visit is in 6 hours: one deadline capped 15 min before the first visit")
    void acceptCapped() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedSeries();
        Instant soon = NOW.plus(Duration.ofHours(6));
        pendingVisits(soon, soon.plus(Duration.ofDays(7)));
        when(providerVerification.isApprovedProvider(PROVIDER)).thenReturn(true);
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.accept("series-1").paymentDueAt()).isEqualTo(soon.minus(Duration.ofMinutes(15)));
    }

    @Test
    @DisplayName("Decline: every pending visit → DECLINED with the reason; one notification")
    void declineSeries() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedSeries();
        List<Booking> visits = pendingVisits(FIRST, FIRST.plus(Duration.ofDays(7)));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

        SeriesDecisionResponse response = service.decline("series-1",
                new DeclineBookingRequest(BookingDeclineReason.NOT_AVAILABLE, null));

        assertThat(response.status()).isEqualTo(BookingStatus.DECLINED);
        assertThat(visits).allSatisfy(b -> {
            assertThat(b.getStatus()).isEqualTo(BookingStatus.DECLINED);
            assertThat(b.getTimeline().get(0).getReason()).isEqualTo("Series declined: Not available at this time");
        });
        verify(notifier, times(1)).declined(any(Booking.class), eq(BookingDeclineReason.NOT_AVAILABLE));
    }

    @Test
    @DisplayName("A visit changed meanwhile (e.g. customer cancelled it) → 409 BOOKING_UPDATE_CONFLICT, nobody notified")
    void acceptConflict() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedSeries();
        pendingVisits(FIRST, FIRST.plus(Duration.ofDays(7)));
        when(providerVerification.isApprovedProvider(PROVIDER)).thenReturn(true);
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new OptimisticLockingFailureException("version"));

        assertThatThrownBy(() -> service.accept("series-1")).satisfies(e -> assertCode(e, "BOOKING_UPDATE_CONFLICT"));
        verifyNoInteractions(notifier);
    }

    // ---------- details and cancel all future visits ----------

    private List<Booking> visitsOfSeries(BookingStatus... statuses) {
        List<Booking> visits = new ArrayList<>();
        // Visit 1 is in the past; the others are in the future, one week apart.
        for (int i = 0; i < statuses.length; i++) {
            Booking b = new Booking();
            b.setId("v-" + (i + 1));
            b.setRef("BK-V" + (i + 1));
            b.setSeriesId("series-1");
            b.setCustomerId(CUSTOMER);
            b.setProviderId(PROVIDER);
            b.setStatus(statuses[i]);
            b.setSlotStart(NOW.minus(Duration.ofDays(6)).plus(Duration.ofDays(7L * i)));
            b.setSlotEnd(b.getSlotStart().plus(Duration.ofHours(1)));
            visits.add(b);
        }
        when(bookingRepository.findBySeriesIdOrderBySlotStartAsc("series-1")).thenReturn(visits);
        return visits;
    }

    @Test
    @DisplayName("Details (customer): totals, ACTIVE, per-visit cancel flags; cancel-all offered while no future visit is paid")
    void details() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedSeries();
        visitsOfSeries(BookingStatus.COMPLETED, BookingStatus.CANCELLED_BY_CUSTOMER, BookingStatus.AWAITING_PAYMENT,
                BookingStatus.AWAITING_PAYMENT);

        var details = service.details("series-1");

        assertThat(details.status()).isEqualTo("ACTIVE");
        assertThat(details.totalVisits()).isEqualTo(4);
        assertThat(details.completed()).isEqualTo(1);
        assertThat(details.cancelled()).isEqualTo(1);
        assertThat(details.upcoming()).isEqualTo(2);
        assertThat(details.canCancelFutureVisits()).isTrue();
        assertThat(details.visits()).extracting(v -> v.canCancel()).containsExactly(false, false, true, true);
        assertThat(details.visits()).extracting(v -> v.index()).containsExactly(1, 2, 3, 4);
    }

    @Test
    @DisplayName("Details: a paid future visit → cancel-all not offered (Part 5); not part of the series → 403")
    void detailsWithPaidVisit() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedSeries();
        visitsOfSeries(BookingStatus.COMPLETED, BookingStatus.AWAITING_PAYMENT, BookingStatus.CONFIRMED);

        assertThat(service.details("series-1").canCancelFutureVisits()).isFalse();
        loginAs("stranger", Role.CUSTOMER);
        assertThatThrownBy(() -> service.details("series-1")).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Series status is worked out from the visits")
    void seriesStatus() {
        assertThat(BookingSeriesServiceImpl.seriesStatus(statusList(BookingStatus.CONFIRMED, BookingStatus.COMPLETED)))
                .isEqualTo("ACTIVE");
        assertThat(BookingSeriesServiceImpl.seriesStatus(statusList(BookingStatus.COMPLETED,
                BookingStatus.CANCELLED_BY_CUSTOMER))).isEqualTo("COMPLETED");
        assertThat(BookingSeriesServiceImpl.seriesStatus(statusList(BookingStatus.CANCELLED_BY_CUSTOMER,
                BookingStatus.EXPIRED))).isEqualTo("CANCELLED");
        assertThat(BookingSeriesServiceImpl.seriesStatus(statusList(BookingStatus.DECLINED, BookingStatus.DECLINED)))
                .isEqualTo("DECLINED");
    }

    private static List<Booking> statusList(BookingStatus... statuses) {
        List<Booking> list = new ArrayList<>();
        for (BookingStatus s : statuses) {
            Booking b = new Booking();
            b.setStatus(s);
            list.add(b);
        }
        return list;
    }

    @Test
    @DisplayName("Cancel all future visits: only future unpaid visits, ONE time for all, one notification, counted once")
    void cancelFutureVisits() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedSeries();
        List<Booking> visits = visitsOfSeries(BookingStatus.COMPLETED, BookingStatus.PENDING_PROVIDER,
                BookingStatus.PENDING_PROVIDER);
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));
        when(cancellationTracker.count(CUSTOMER, com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty.CUSTOMER,
                NOW)).thenReturn(1L);

        var response = service.cancelFutureVisits("series-1", new com.gamagerecruiters.marketplace.modules.booking.dto
                .CancelBookingRequest(com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason
                .CHANGE_OF_PLANS, null));

        assertThat(response.cancelledBookingIds()).containsExactly("v-2", "v-3");
        assertThat(response.cancellationsInWindow()).isEqualTo(1);
        assertThat(visits.get(0).getStatus()).isEqualTo(BookingStatus.COMPLETED);
        assertThat(visits.subList(1, 3)).allSatisfy(b -> {
            assertThat(b.getStatus()).isEqualTo(BookingStatus.CANCELLED_BY_CUSTOMER);
            assertThat(b.getTimeline().get(0).getChangedAt()).isEqualTo(NOW);
            assertThat(b.getTimeline().get(0).getReason())
                    .isEqualTo("Withdrawn by customer (all future visits): Change of plans");
        });
        verify(notifier, times(1)).withdrawn(any(Booking.class));
    }

    @Test
    @DisplayName("Cancel all: a future visit already paid → 409 PAID_CANCELLATION_UNAVAILABLE, nothing changed; provider → 403")
    void cancelFutureRefused() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedSeries();
        visitsOfSeries(BookingStatus.COMPLETED, BookingStatus.AWAITING_PAYMENT, BookingStatus.CONFIRMED);
        var request = new com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest(
                com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason.CHANGE_OF_PLANS, null);

        assertThatThrownBy(() -> service.cancelFutureVisits("series-1", request))
                .satisfies(e -> assertCode(e, "PAID_CANCELLATION_UNAVAILABLE"));
        verify(bookingRepository, never()).save(any(Booking.class));

        loginAs(PROVIDER, Role.PROVIDER);
        assertThatThrownBy(() -> service.cancelFutureVisits("series-1", request))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(notifier);
    }

    @Test
    @DisplayName("Another provider → 403; nothing pending → 409 SERIES_NOT_PENDING; deadline passed → 409")
    void decisionRefusals() {
        loginAs("prov-2", Role.PROVIDER);
        storedSeries();
        assertThatThrownBy(() -> service.accept("series-1")).isInstanceOf(AccessDeniedException.class);

        loginAs(PROVIDER, Role.PROVIDER);
        when(mongoTemplate.find(any(Query.class), eq(Booking.class))).thenReturn(new ArrayList<>());
        assertThatThrownBy(() -> service.accept("series-1")).satisfies(e -> assertCode(e, "SERIES_NOT_PENDING"));

        List<Booking> late = pendingVisits(FIRST);
        late.get(0).setResponseDeadline(NOW.minusSeconds(1));
        assertThatThrownBy(() -> service.decline("series-1",
                new DeclineBookingRequest(BookingDeclineReason.NOT_AVAILABLE, null)))
                .satisfies(e -> assertCode(e, "RESPONSE_DEADLINE_PASSED"));
        verify(bookingRepository, never()).save(any(Booking.class));
        verify(slotService, never()).isSlotAvailable(any(), any(), anyInt());
    }
}
