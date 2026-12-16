package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingAddOnSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingReceiptDetails;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

/** WP05-DEF-007: read-only receipt display details for the WP07 customer receipt. */
@ExtendWith(MockitoExtension.class)
class BookingFacadeReceiptTest {

    private static final Instant NOW = Instant.parse("2026-12-16T05:00:00Z");
    private static final String CUSTOMER = "c-1";
    private static final String PROVIDER = "p-1";

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private BookingNotifier notifier;

    private BookingFacadeImpl facade;

    @BeforeEach
    void setUp() {
        facade = new BookingFacadeImpl(bookingRepository, new BookingPaymentPolicy(15, 15), notifier,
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

    private static Booking paidBooking() {
        Booking booking = new Booking();
        booking.setId("b-1");
        booking.setRef("BK-20261216-ABCDEF");
        booking.setCustomerId(CUSTOMER);
        booking.setProviderId(PROVIDER);
        booking.setListingId("l-1");
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setSlotStart(Instant.parse("2026-12-29T03:30:00Z"));
        booking.setSlotEnd(Instant.parse("2026-12-29T05:30:00Z"));
        booking.setNotes("Ring 0771234567");
        booking.setPriceSnapshot(new BookingPriceSnapshot("QA Home Cleaning", "cat-1", "FIXED",
                new BigDecimal("5000.00"),
                List.of(new BookingAddOnSnapshot("ao-1", "Window cleaning", new BigDecimal("1500.00"), 30)),
                new BigDecimal("6500.00"), "LKR", new BigDecimal("0.10"), 150,
                Instant.parse("2026-12-15T10:00:00Z")));
        return booking;
    }

    @Test
    @DisplayName("The booking's customer gets the receipt details from the booking's own price snapshot")
    void customerGetsReceiptDetails() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(paidBooking()));

        BookingReceiptDetails details = facade.getReceiptDetails("b-1");

        assertThat(details.bookingId()).isEqualTo("b-1");
        assertThat(details.bookingRef()).isEqualTo("BK-20261216-ABCDEF");
        assertThat(details.serviceTitle()).isEqualTo("QA Home Cleaning");
        assertThat(details.slotStart()).isEqualTo(Instant.parse("2026-12-29T03:30:00Z"));
        assertThat(details.slotEnd()).isEqualTo(Instant.parse("2026-12-29T05:30:00Z"));
        assertThat(details.durationMinutes()).isEqualTo(150);
        assertThat(details.pricingModel()).isEqualTo("FIXED");
        assertThat(details.basePrice()).isEqualByComparingTo("5000.00");
        assertThat(details.addOns()).containsExactly(
                new BookingReceiptDetails.ReceiptAddOn("Window cleaning", new BigDecimal("1500.00")));
        assertThat(details.totalPrice()).isEqualByComparingTo("6500.00");
        assertThat(details.currency()).isEqualTo("LKR");
    }

    @Test
    @DisplayName("Read-only: nothing is saved")
    void readOnly() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(paidBooking()));

        facade.getReceiptDetails("b-1");

        verify(bookingRepository).findById("b-1");
        verifyNoMoreInteractions(bookingRepository);
    }

    @Test
    @DisplayName("Another customer → 403, no details")
    void otherCustomerDenied() {
        loginAs("c-other", Role.CUSTOMER);
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(paidBooking()));

        assertThatThrownBy(() -> facade.getReceiptDetails("b-1")).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("The booking's provider is not a payment reader → 403")
    void providerDenied() {
        loginAs(PROVIDER, Role.PROVIDER);
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(paidBooking()));

        assertThatThrownBy(() -> facade.getReceiptDetails("b-1")).isInstanceOf(AccessDeniedException.class);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "SUPER_ADMIN", "FINANCE_ADMIN"})
    @DisplayName("Payment admins can read any booking's receipt details")
    void paymentAdminsAllowed(Role role) {
        loginAs("admin-1", role);
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(paidBooking()));

        assertThat(facade.getReceiptDetails("b-1").serviceTitle()).isEqualTo("QA Home Cleaning");
    }

    @Test
    @DisplayName("WP07 trusted PAYMENT_PROCESSING call without a logged-in user is allowed")
    void trustedPaymentProcessingAllowed() {
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(paidBooking()));

        BookingReceiptDetails details = TrustedBookingSystemCall.run(
                TrustedBookingSystemCall.Purpose.PAYMENT_PROCESSING, () -> facade.getReceiptDetails("b-1"));

        assertThat(details.bookingRef()).isEqualTo("BK-20261216-ABCDEF");
    }

    @Test
    @DisplayName("No logged-in user and no trusted call → 401")
    void unauthenticated() {
        assertThatThrownBy(() -> facade.getReceiptDetails("b-1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    @DisplayName("Unknown booking → 404 BOOKING_NOT_FOUND")
    void unknownBooking() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        when(bookingRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> facade.getReceiptDetails("missing"))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode()).isEqualTo("BOOKING_NOT_FOUND"));
    }

    @Test
    @DisplayName("Booking without a price snapshot → 409 PRICE_SNAPSHOT_MISSING")
    void missingPriceSnapshot() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        Booking booking = paidBooking();
        booking.setPriceSnapshot(null);
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> facade.getReceiptDetails("b-1"))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode()).isEqualTo("PRICE_SNAPSHOT_MISSING"));
    }

    @Test
    @DisplayName("A booking without add-ons gives an empty add-on list, never null")
    void noAddOns() {
        loginAs(CUSTOMER, Role.CUSTOMER);
        Booking booking = paidBooking();
        BookingPriceSnapshot p = booking.getPriceSnapshot();
        booking.setPriceSnapshot(new BookingPriceSnapshot(p.serviceTitle(), p.categoryId(), p.pricingModel(),
                p.basePrice(), null, new BigDecimal("5000.00"), p.currency(), p.commissionRate(), 120,
                p.capturedAt()));
        when(bookingRepository.findById("b-1")).thenReturn(Optional.of(booking));

        assertThat(facade.getReceiptDetails("b-1").addOns()).isEmpty();
    }
}
