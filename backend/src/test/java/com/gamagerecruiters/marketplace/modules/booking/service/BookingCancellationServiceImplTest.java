package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancellationPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

@ExtendWith(MockitoExtension.class)
class BookingCancellationServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-11-30T06:00:00Z");
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private CancellationTracker cancellationTracker;

    @Mock
    private BookingNotifier notifier;

    private BookingCancellationServiceImpl service;
    private Booking booking;

    @BeforeEach
    void setUp() {
        service = new BookingCancellationServiceImpl(bookingRepository, cancellationTracker,
                new CancellationPolicy(30, 3, 5, 7, 1), notifier, new PaidCancellationPolicy(() -> 30),
                Clock.fixed(NOW, ZoneOffset.UTC));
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

    private Booking stored(BookingStatus status) {
        booking = new Booking();
        booking.setId("b-1");
        booking.setRef("BK-1");
        booking.setCustomerId(CUSTOMER);
        booking.setProviderId(PROVIDER);
        booking.setStatus(status);
        booking.setSlotStart(NOW.plus(Duration.ofDays(2)));
        booking.setSlotEnd(NOW.plus(Duration.ofDays(2)).plus(Duration.ofHours(1)));
        booking.setPriceSnapshot(new BookingPriceSnapshot("Deep House Cleaning", "cat-1", "FIXED",
                new BigDecimal("6500"), List.of(), new BigDecimal("6500"), "LKR", new BigDecimal("0.10"), 60, NOW));
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(booking));
        return booking;
    }

    private Booking storedPaid(BookingStatus status, Duration beforeStart) {
        Booking paid = stored(status);
        paid.setSlotStart(NOW.plus(beforeStart));
        paid.setSlotEnd(NOW.plus(beforeStart).plus(Duration.ofHours(1)));
        return paid;
    }

    private void givenSaveReturnsArgument() {
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static CancelBookingRequest reason(BookingCancelReason reason) {
        return new CancelBookingRequest(reason, null);
    }

    /** What the frontend does for a paid booking: open the preview, then confirm its money terms. */
    private CancelBookingResponse cancelAsConfirmed(BookingCancelReason reason) {
        String termsId = service.preview("b-1").paid().termsId();
        return service.cancel("b-1", new CancelBookingRequest(reason, null, termsId));
    }

    private BookingCancellationServiceImpl serviceAt(Instant now, IntSupplier penaltyPercent) {
        return new BookingCancellationServiceImpl(bookingRepository, cancellationTracker,
                new CancellationPolicy(30, 3, 5, 7, 1), notifier, new PaidCancellationPolicy(penaltyPercent),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private static void assertCode(Throwable e, String code) {
        assertThat(((ApiException) e).getErrorCode()).isEqualTo(code);
    }

    // ---------- customer ----------

    @Test
    @DisplayName("Customer withdraws a pending request → CANCELLED_BY_CUSTOMER, provider gets BOOKING_WITHDRAWN, counted")
    void customerWithdraws() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.PENDING_PROVIDER);
        givenSaveReturnsArgument();
        when(cancellationTracker.count(CUSTOMER, BookingParty.CUSTOMER, NOW)).thenReturn(1L);

        CancelBookingResponse response = service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS));

        assertThat(response.status()).isEqualTo(BookingStatus.CANCELLED_BY_CUSTOMER);
        assertThat(response.countsTowardsLimit()).isTrue();
        assertThat(response.cancellationsInWindow()).isEqualTo(1);
        assertThat(response.windowDays()).isEqualTo(30);
        assertThat(booking.getTimeline()).hasSize(1);
        assertThat(booking.getTimeline().get(0).getFromStatus()).isEqualTo(BookingStatus.PENDING_PROVIDER);
        assertThat(booking.getTimeline().get(0).getChangedBy()).isEqualTo(CUSTOMER);
        assertThat(booking.getTimeline().get(0).getReason()).isEqualTo("Withdrawn by customer: Change of plans");
        verify(notifier).withdrawn(booking);
        verify(notifier, never()).cancelled(any(), any());
    }

    @Test
    @DisplayName("Customer cancels before paying → CANCELLED_BY_CUSTOMER, provider gets BOOKING_CANCELLED")
    void customerCancelsBeforePaying() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.AWAITING_PAYMENT);
        givenSaveReturnsArgument();

        CancelBookingResponse response = service.cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.OTHER, "  Moving house  "));

        assertThat(response.status()).isEqualTo(BookingStatus.CANCELLED_BY_CUSTOMER);
        assertThat(booking.getTimeline().get(0).getReason()).isEqualTo("Cancelled by customer: Other - Moving house");
        verify(notifier).cancelled(booking, BookingParty.CUSTOMER);
    }

    // ---------- provider ----------

    @Test
    @DisplayName("Provider cancels before payment → CANCELLED_BY_PROVIDER, customer notified, NOT counted (no penalty)")
    void providerCancelsBeforePayment() {
        loginAs(PROVIDER, Role.PROVIDER);
        stored(BookingStatus.AWAITING_PAYMENT);
        givenSaveReturnsArgument();

        CancelBookingResponse response = service.cancel("b-1", reason(BookingCancelReason.EMERGENCY));

        assertThat(response.status()).isEqualTo(BookingStatus.CANCELLED_BY_PROVIDER);
        assertThat(response.countsTowardsLimit()).isFalse();
        assertThat(booking.getTimeline().get(0).getReason()).isEqualTo("Cancelled by provider: Emergency");
        verify(notifier).cancelled(booking, BookingParty.PROVIDER);
    }

    @Test
    @DisplayName("Provider on a pending request → 409 DECLINE_INSTEAD, nothing saved")
    void providerMustDeclinePending() {
        loginAs(PROVIDER, Role.PROVIDER);
        stored(BookingStatus.PENDING_PROVIDER);

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.EMERGENCY)))
                .satisfies(e -> assertCode(e, "DECLINE_INSTEAD"));
        verify(bookingRepository, never()).save(any(Booking.class));
        verifyNoInteractions(notifier);
    }

    // ---------- refused ----------

    // ---------- paid cancellation (BR-006, penalty) ----------

    @Test
    @DisplayName("Customer cancels a paid booking 24 h+ before → 100% refund saved as PENDING for WP07, provider notified")
    void customerPaidFullRefund() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(30));
        givenSaveReturnsArgument();

        CancelBookingResponse response = cancelAsConfirmed(BookingCancelReason.CHANGE_OF_PLANS);

        assertThat(response.status()).isEqualTo(BookingStatus.CANCELLED_BY_CUSTOMER);
        CancellationFinancialSnapshot snapshot = booking.getCancellationSettlement();
        assertThat(snapshot.cancelledBy()).isEqualTo(BookingParty.CUSTOMER);
        assertThat(snapshot.cancelledAt()).isEqualTo(NOW);
        assertThat(snapshot.basisAmount()).isEqualByComparingTo("6500.00");
        assertThat(snapshot.refundPercent()).isEqualTo(100);
        assertThat(snapshot.refundAmount()).isEqualByComparingTo("6500.00");
        assertThat(snapshot.penaltyAmount()).isEqualByComparingTo("0.00");
        assertThat(snapshot.settlementStatus()).isEqualTo(CancellationSettlementStatus.PENDING);
        // Due for the WP07 hand-over at once, no failed attempts yet.
        assertThat(booking.getSettlementNextAttemptAt()).isEqualTo(NOW);
        assertThat(booking.getSettlementAttempts()).isZero();
        assertThat(snapshot.hoursBeforeStart()).isEqualByComparingTo("30.00");
        assertThat(response.paid().refundAmount()).isEqualByComparingTo("6500.00");
        assertThat(booking.getTimeline().get(0).getFromStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(notifier).cancelled(booking, BookingParty.CUSTOMER);
    }

    @Test
    @DisplayName("Customer cancels 6 – 24 h before → 50% refund; after the start (IN_PROGRESS) → 0%")
    void customerPaidPartialAndAfterStart() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(10));
        givenSaveReturnsArgument();
        cancelAsConfirmed(BookingCancelReason.CHANGE_OF_PLANS);
        assertThat(booking.getCancellationSettlement().refundPercent()).isEqualTo(50);
        assertThat(booking.getCancellationSettlement().refundAmount()).isEqualByComparingTo("3250.00");

        storedPaid(BookingStatus.IN_PROGRESS, Duration.ofMinutes(-30));
        CancelBookingResponse response = cancelAsConfirmed(BookingCancelReason.CHANGE_OF_PLANS);
        assertThat(booking.getCancellationSettlement().refundPercent()).isZero();
        assertThat(booking.getCancellationSettlement().refundAmount()).isEqualByComparingTo("0.00");
        assertThat(booking.getCancellationSettlement().hoursBeforeStart()).isEqualByComparingTo("-0.50");
        assertThat(response.paid().afterStart()).isTrue();
    }

    @Test
    @DisplayName("Provider cancels a paid booking → customer 100% back, 30% penalty, counted")
    void providerPaidPenalty() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(2));
        givenSaveReturnsArgument();

        CancelBookingResponse response = cancelAsConfirmed(BookingCancelReason.EMERGENCY);

        assertThat(response.status()).isEqualTo(BookingStatus.CANCELLED_BY_PROVIDER);
        assertThat(response.countsTowardsLimit()).isTrue();
        CancellationFinancialSnapshot snapshot = booking.getCancellationSettlement();
        assertThat(snapshot.refundPercent()).isEqualTo(100);
        assertThat(snapshot.refundAmount()).isEqualByComparingTo("6500.00");
        assertThat(snapshot.penaltyPercent()).isEqualTo(30);
        assertThat(snapshot.penaltyAmount()).isEqualByComparingTo("1950.00");
        assertThat(snapshot.policy().providerPenaltyPercent()).isEqualTo(30);
        verify(notifier).cancelled(booking, BookingParty.PROVIDER);
    }

    @Test
    @DisplayName("Paid cancellation that fails to save (changed at the same time) → 409, nothing notified")
    void paidConcurrentChange() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(30));
        when(bookingRepository.save(any(Booking.class))).thenThrow(new OptimisticLockingFailureException("version"));

        assertThatThrownBy(() -> cancelAsConfirmed(BookingCancelReason.CHANGE_OF_PLANS))
                .satisfies(e -> assertCode(e, "BOOKING_UPDATE_CONFLICT"));
        verifyNoInteractions(notifier);
    }

    @Test
    @DisplayName("Paid booking without a price record → 409 PRICE_SNAPSHOT_MISSING, nothing saved")
    void paidWithoutPrice() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(30)).setPriceSnapshot(null);

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS)))
                .satisfies(e -> assertCode(e, "PRICE_SNAPSHOT_MISSING"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    // ---------- confirmed money terms (preview → confirm) ----------

    @Test
    @DisplayName("Paid cancellation without the confirmed terms → 409 CANCELLATION_TERMS_CHANGED, nothing saved")
    void paidWithoutConfirmedTerms() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(30));

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS)))
                .satisfies(e -> assertCode(e, "CANCELLATION_TERMS_CHANGED"));
        assertThatThrownBy(() -> service.cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, null, "not-the-terms")))
                .satisfies(e -> assertCode(e, "CANCELLATION_TERMS_CHANGED"));
        assertUnchanged();
    }

    @Test
    @DisplayName("Preview shows 100% just before the 24 h boundary; confirmed after it (now 50%) → 409, nothing saved")
    void crossing24HourBoundary() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(24).plusSeconds(30));
        CancellationPreviewResponse preview = service.preview("b-1");
        assertThat(preview.paid().refundPercent()).isEqualTo(100);

        BookingCancellationServiceImpl oneMinuteLater = serviceAt(NOW.plusSeconds(60), () -> 30);
        assertThatThrownBy(() -> oneMinuteLater.cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, null, preview.paid().termsId())))
                .satisfies(e -> assertCode(e, "CANCELLATION_TERMS_CHANGED"));
        assertUnchanged();

        // The refreshed preview (50%) can be confirmed.
        givenSaveReturnsArgument();
        String refreshed = oneMinuteLater.preview("b-1").paid().termsId();
        CancelBookingResponse response = oneMinuteLater.cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, null, refreshed));
        assertThat(response.paid().refundPercent()).isEqualTo(50);
        assertThat(booking.getCancellationSettlement().refundAmount()).isEqualByComparingTo("3250.00");
    }

    @Test
    @DisplayName("Preview shows 50% just before the 6 h boundary; confirmed after it (now 0%) → 409, nothing saved")
    void crossing6HourBoundary() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(6).plusSeconds(30));
        CancellationPreviewResponse preview = service.preview("b-1");
        assertThat(preview.paid().refundPercent()).isEqualTo(50);

        assertThatThrownBy(() -> serviceAt(NOW.plusSeconds(60), () -> 30).cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, null, preview.paid().termsId())))
                .satisfies(e -> assertCode(e, "CANCELLATION_TERMS_CHANGED"));
        assertUnchanged();
    }

    @Test
    @DisplayName("Provider penalty setting changes between preview and confirm → 409; the same terms later still pass")
    void penaltySettingChanged() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(30));
        AtomicInteger penalty = new AtomicInteger(30);
        BookingCancellationServiceImpl configurable = serviceAt(NOW, penalty::get);
        String termsId = configurable.preview("b-1").paid().termsId();

        penalty.set(40);
        assertThatThrownBy(() -> configurable.cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.EMERGENCY, null, termsId)))
                .satisfies(e -> assertCode(e, "CANCELLATION_TERMS_CHANGED"));
        assertUnchanged();

        // Same amounts a minute later (no time boundary for a provider) → the original confirmation is accepted.
        penalty.set(30);
        givenSaveReturnsArgument();
        CancelBookingResponse response = serviceAt(NOW.plusSeconds(60), penalty::get).cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.EMERGENCY, null, termsId));
        assertThat(response.paid().penaltyAmount()).isEqualByComparingTo("1950.00");
    }

    private void assertUnchanged() {
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getCancellationSettlement()).isNull();
        assertThat(booking.getSettlementNextAttemptAt()).isNull();
        verify(bookingRepository, never()).save(any(Booking.class));
        verifyNoInteractions(notifier);
    }

    @Test
    @DisplayName("Unpaid cancellation never stores a settlement snapshot")
    void unpaidHasNoSnapshot() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.AWAITING_PAYMENT);
        givenSaveReturnsArgument();

        CancelBookingResponse response = service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS));

        assertThat(booking.getCancellationSettlement()).isNull();
        assertThat(response.paid()).isNull();
    }

    @Test
    @DisplayName("Reaching the warning threshold sends CANCELLATION_WARNING to the user who cancelled (once)")
    void cancellationWarning() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.AWAITING_PAYMENT);
        givenSaveReturnsArgument();
        when(cancellationTracker.count(CUSTOMER, BookingParty.CUSTOMER, NOW)).thenReturn(3L);

        service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS));

        verify(notifier).cancellationWarning(CUSTOMER, booking);
    }

    @Test
    @DisplayName("Below or above the threshold, or a cancellation that does not count → no warning")
    void noCancellationWarning() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.AWAITING_PAYMENT);
        givenSaveReturnsArgument();
        when(cancellationTracker.count(CUSTOMER, BookingParty.CUSTOMER, NOW)).thenReturn(4L);
        service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS));

        loginAs(PROVIDER, Role.PROVIDER);
        stored(BookingStatus.AWAITING_PAYMENT);
        when(cancellationTracker.count(PROVIDER, BookingParty.PROVIDER, NOW)).thenReturn(3L);
        service.cancel("b-1", reason(BookingCancelReason.EMERGENCY));

        verify(notifier, never()).cancellationWarning(any(), any());
    }

    @ParameterizedTest(name = "{0} → 409 BOOKING_NOT_CANCELLABLE")
    @EnumSource(value = BookingStatus.class, names = {"COMPLETED", "DECLINED", "EXPIRED", "CANCELLED_BY_CUSTOMER",
            "CANCELLED_BY_PROVIDER", "COMPLETION_PENDING", "DISPUTED"})
    @DisplayName("Finished or other statuses cannot be cancelled")
    void notCancellable(BookingStatus status) {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(status);

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS)))
                .satisfies(e -> assertCode(e, "BOOKING_NOT_CANCELLABLE"));
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    // ---------- reason validation (C-09) ----------

    @Test
    @DisplayName("A provider reason used by the customer → 400 INVALID_CANCEL_REASON")
    void reasonOfOtherParty() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.PENDING_PROVIDER);

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.ILLNESS)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getErrorCode()).isEqualTo("INVALID_CANCEL_REASON");
                });
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    @Test
    @DisplayName("Other without a note → 400 CANCEL_NOTE_REQUIRED; note with a dropdown reason → 400 CANCEL_NOTE_NOT_ALLOWED")
    void noteRules() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.PENDING_PROVIDER);

        assertThatThrownBy(() -> service.cancel("b-1", new CancelBookingRequest(BookingCancelReason.OTHER, "  ")))
                .satisfies(e -> assertCode(e, "CANCEL_NOTE_REQUIRED"));
        assertThatThrownBy(() -> service.cancel("b-1",
                new CancelBookingRequest(BookingCancelReason.CHANGE_OF_PLANS, "because")))
                .satisfies(e -> assertCode(e, "CANCEL_NOTE_NOT_ALLOWED"));
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    // ---------- access and concurrency ----------

    @Test
    @DisplayName("Not part of the booking → 403; unknown booking → 404")
    void access() {
        loginAs("stranger", Role.CUSTOMER);
        stored(BookingStatus.PENDING_PROVIDER);

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS)))
                .isInstanceOf(AccessDeniedException.class);
        when(bookingRepository.findById("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.preview("missing")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("Changed at the same time (e.g. payment confirmed) → 409 BOOKING_UPDATE_CONFLICT, nobody notified")
    void concurrentChange() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.AWAITING_PAYMENT);
        when(bookingRepository.save(any(Booking.class))).thenThrow(new OptimisticLockingFailureException("version"));

        assertThatThrownBy(() -> service.cancel("b-1", reason(BookingCancelReason.CHANGE_OF_PLANS)))
                .satisfies(e -> assertCode(e, "BOOKING_UPDATE_CONFLICT"));
        verifyNoInteractions(notifier);
    }

    // ---------- preview ----------

    @Test
    @DisplayName("Preview (customer, pending): withdraw, counted, customer reasons, 30-day count and thresholds")
    void previewCustomer() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.PENDING_PROVIDER);
        when(cancellationTracker.count(CUSTOMER, BookingParty.CUSTOMER, NOW)).thenReturn(2L);

        CancellationPreviewResponse preview = service.preview("b-1");

        assertThat(preview.party()).isEqualTo(BookingParty.CUSTOMER);
        assertThat(preview.canCancel()).isTrue();
        assertThat(preview.unavailableCode()).isNull();
        assertThat(preview.withdraw()).isTrue();
        assertThat(preview.countsTowardsLimit()).isTrue();
        assertThat(preview.cancellationsInWindow()).isEqualTo(2);
        assertThat(preview.warningThreshold()).isEqualTo(3);
        assertThat(preview.reviewThreshold()).isEqualTo(5);
        assertThat(preview.reasons()).extracting(CancellationPreviewResponse.ReasonOption::code)
                .containsExactly("CHANGE_OF_PLANS", "FOUND_ANOTHER_PROVIDER", "BOOKED_BY_MISTAKE", "OTHER");
        assertThat(preview.reasons()).filteredOn(CancellationPreviewResponse.ReasonOption::noteRequired)
                .extracting(CancellationPreviewResponse.ReasonOption::code).containsExactly("OTHER");
    }

    @Test
    @DisplayName("Preview (provider, confirmed): can cancel, counted, shows refund 100% and the 30% penalty, provider reasons")
    void previewProviderPaid() {
        loginAs(PROVIDER, Role.PROVIDER);
        storedPaid(BookingStatus.CONFIRMED, Duration.ofHours(30));

        CancellationPreviewResponse preview = service.preview("b-1");

        assertThat(preview.party()).isEqualTo(BookingParty.PROVIDER);
        assertThat(preview.canCancel()).isTrue();
        assertThat(preview.unavailableCode()).isNull();
        assertThat(preview.countsTowardsLimit()).isTrue();
        assertThat(preview.paid().refundPercent()).isEqualTo(100);
        assertThat(preview.paid().penaltyPercent()).isEqualTo(30);
        assertThat(preview.paid().penaltyAmount()).isEqualByComparingTo("1950.00");
        assertThat(preview.paid().termsId()).hasSize(32);
        assertThat(preview.paid().afterStart()).isFalse();
        assertThat(preview.reasons()).extracting(CancellationPreviewResponse.ReasonOption::code)
                .containsExactly("EMERGENCY", "ILLNESS", "EQUIPMENT_OR_VEHICLE_PROBLEM", "OTHER");
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    @Test
    @DisplayName("Preview (customer, unpaid): no money part")
    void previewUnpaidHasNoMoney() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        stored(BookingStatus.AWAITING_PAYMENT);

        assertThat(service.preview("b-1").paid()).isNull();
    }
}
