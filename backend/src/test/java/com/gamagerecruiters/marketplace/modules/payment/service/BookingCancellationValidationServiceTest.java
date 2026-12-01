package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingCancellationInfo;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPaymentSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;

class BookingCancellationValidationServiceTest {

    private static final String BOOKING_ID = "booking-001";
    private static final String KEY = "cancel-booking-001";
    private static final String CUSTOMER = "customer-001";
    private static final String PROVIDER = "provider-001";

    private static final BigDecimal AMOUNT = money("10000");
    private static final BigDecimal COMMISSION = money("1000");
    private static final BigDecimal ZERO = money("0");

    private static final Instant CANCELLED_AT = Instant.parse("2026-11-29T10:00:00Z");

    private BookingFacade bookingFacade;

    private BookingFinancialSnapshotService financialSnapshotService;

    private PlatformSettingsService settingsService;

    private BookingCancellationValidationService service;

    @BeforeEach
    void setUp() {

        SecurityContextHolder.clearContext();

        bookingFacade = mock(BookingFacade.class);

        financialSnapshotService = mock(BookingFinancialSnapshotService.class);

        settingsService = mock(PlatformSettingsService.class);

        service = new BookingCancellationValidationService(
                bookingFacade,
                financialSnapshotService,
                new CancellationRefundCalculator(),
                settingsService);

        when(settingsService.getInt("provider_penalty_pct", 30))
                .thenReturn(30);

        configureCancellation(BookingParty.CUSTOMER, 24);

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT,
                ZERO);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void acceptsFullCustomerRefundAtTwentyFourHours() {

        BookingCancellationSettlement result = submit(AMOUNT, ZERO);

        assertEquals(100, result.getRefundPercent());
        assertEquals(AMOUNT, result.getRefundAmount());
        assertEquals(0, result.getPenaltyPercent());
        assertEquals(ZERO, result.getPenaltyAmount());

        assertEquals(
                BookingCancellationSettlementStatus.PENDING,
                result.getStatus());

        verifyNoInteractions(settingsService);
    }

    @Test
    void acceptsPartialCustomerRefundAtSixHours() {

        configureCancellation(BookingParty.CUSTOMER, 6);

        BookingCancellationSettlement result = submit(money("5000"), ZERO);

        assertEquals(50, result.getRefundPercent());
        assertEquals(money("5000"), result.getRefundAmount());
        assertEquals(ZERO, result.getPenaltyAmount());
    }

    @Test
    void acceptsPartialCustomerRefundAtTwentyThreeHours() {

        configureCancellation(BookingParty.CUSTOMER, 23);

        assertEquals(
                50,
                submit(money("5000"), ZERO).getRefundPercent());
    }

    @Test
    void acceptsZeroRefundUnderSixHours() {

        configureCancellation(BookingParty.CUSTOMER, 5);

        BookingCancellationSettlement result = submit(ZERO, ZERO);

        assertEquals(0, result.getRefundPercent());
        assertEquals(ZERO, result.getRefundAmount());
        assertEquals(ZERO, result.getPenaltyAmount());
    }

    @Test
    void providerCancellationRequiresFullRefundAndPenalty() {

        configureCancellation(BookingParty.PROVIDER, 2);

        BookingCancellationSettlement result = submit(AMOUNT, money("3000"));

        assertEquals(100, result.getRefundPercent());
        assertEquals(AMOUNT, result.getRefundAmount());
        assertEquals(30, result.getPenaltyPercent());
        assertEquals(money("3000"), result.getPenaltyAmount());

        verify(settingsService)
                .getInt("provider_penalty_pct", 30);
    }

    @Test
    void usesConfiguredProviderPenaltyPercentage() {

        configureCancellation(BookingParty.PROVIDER, 24);

        when(settingsService.getInt("provider_penalty_pct", 30))
                .thenReturn(20);

        BookingCancellationSettlement result = submit(AMOUNT, money("2000"));

        assertEquals(20, result.getPenaltyPercent());
        assertEquals(money("2000"), result.getPenaltyAmount());
    }

    @Test
    void supportsConfiguredZeroProviderPenalty() {

        configureCancellation(BookingParty.PROVIDER, 24);

        when(settingsService.getInt("provider_penalty_pct", 30))
                .thenReturn(0);

        assertEquals(
                ZERO,
                submit(AMOUNT, ZERO).getPenaltyAmount());
    }

    @Test
    void supportsConfiguredMaximumProviderPenalty() {

        configureCancellation(BookingParty.PROVIDER, 24);

        when(settingsService.getInt("provider_penalty_pct", 30))
                .thenReturn(100);

        assertEquals(
                AMOUNT,
                submit(AMOUNT, AMOUNT).getPenaltyAmount());
    }

    @Test
    void rejectsIncorrectCustomerRefund() {

        assertThrows(
                IllegalArgumentException.class,
                () -> submit(money("5000"), ZERO));
    }

    @Test
    void rejectsPenaltyForCustomerCancellation() {

        assertThrows(
                IllegalArgumentException.class,
                () -> submit(AMOUNT, money("1000")));
    }

    @Test
    void rejectsIncorrectProviderPenalty() {

        configureCancellation(BookingParty.PROVIDER, 24);

        assertThrows(
                IllegalArgumentException.class,
                () -> submit(AMOUNT, money("2000")));
    }

    @Test
    void rejectsPartialRefundForProviderCancellation() {

        configureCancellation(BookingParty.PROVIDER, 24);

        assertThrows(
                IllegalArgumentException.class,
                () -> submit(money("5000"), money("3000")));
    }

    @Test
    void rejectsNegativeConfiguredPenalty() {

        configureCancellation(BookingParty.PROVIDER, 24);

        when(settingsService.getInt("provider_penalty_pct", 30))
                .thenReturn(-1);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsConfiguredPenaltyAboveOneHundred() {

        configureCancellation(BookingParty.PROVIDER, 24);

        when(settingsService.getInt("provider_penalty_pct", 30))
                .thenReturn(101);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, AMOUNT));
    }

    @Test
    void rejectsUnpaidCancellation() {

        when(bookingFacade.getCancellationInfo(BOOKING_ID))
                .thenReturn(new BookingCancellationInfo(
                        BOOKING_ID,
                        BookingStatus.CANCELLED_BY_CUSTOMER,
                        true,
                        BookingParty.CUSTOMER,
                        BookingStatus.AWAITING_PAYMENT,
                        CANCELLED_AT,
                        false,
                        true));

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));

        verifyNoInteractions(financialSnapshotService);
    }

    @Test
    void rejectsNonCancelledBooking() {

        when(bookingFacade.getCancellationInfo(BOOKING_ID))
                .thenReturn(new BookingCancellationInfo(
                        BOOKING_ID,
                        BookingStatus.CONFIRMED,
                        false,
                        null,
                        null,
                        null,
                        true,
                        false));

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));

        verifyNoInteractions(financialSnapshotService);
    }

    @Test
    void rejectsMismatchedCancellationIdentity() {

        when(bookingFacade.getCancellationInfo(BOOKING_ID))
                .thenReturn(new BookingCancellationInfo(
                        "different-booking",
                        BookingStatus.CANCELLED_BY_CUSTOMER,
                        true,
                        BookingParty.CUSTOMER,
                        BookingStatus.CONFIRMED,
                        CANCELLED_AT,
                        true,
                        false));

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsMismatchedCustomer() {

        configureFinancialSnapshot(
                "different-customer",
                PROVIDER,
                "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT,
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsMismatchedProvider() {

        configureFinancialSnapshot(
                CUSTOMER,
                "different-provider",
                "LKR",
                PaymentStatus.CAPTURED,
                AMOUNT,
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsUnsupportedCurrency() {

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "USD",
                PaymentStatus.CAPTURED,
                AMOUNT,
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsPaymentAmountMismatch() {

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "LKR",
                PaymentStatus.CAPTURED,
                money("9000"),
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsInitiatedPayment() {

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "LKR",
                PaymentStatus.INITIATED,
                AMOUNT,
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsPaymentWithPendingRefund() {

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "LKR",
                PaymentStatus.REFUND_PENDING,
                AMOUNT,
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsPreviouslyRefundedPayment() {

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "LKR",
                PaymentStatus.PARTIALLY_REFUNDED,
                AMOUNT,
                money("1000"));

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsPreviouslyReleasedPayment() {

        configureFinancialSnapshot(
                CUSTOMER,
                PROVIDER,
                "LKR",
                PaymentStatus.RELEASED,
                AMOUNT,
                ZERO);

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));
    }

    @Test
    void rejectsInvalidIdempotencyKey() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.validateNewSettlement(
                        BOOKING_ID,
                        AMOUNT,
                        ZERO,
                        "invalid-key"));

        verifyNoInteractions(
                bookingFacade,
                financialSnapshotService);
    }

    @Test
    void rejectsInvalidMonetaryPrecision() {

        assertThrows(
                IllegalArgumentException.class,
                () -> submit(new BigDecimal("100.001"), ZERO));

        verifyNoInteractions(
                bookingFacade,
                financialSnapshotService);
    }

    @Test
    void rejectsAuthenticatedUserElevation() {

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        CUSTOMER,
                        "credentials",
                        List.of()));

        assertThrows(
                IllegalStateException.class,
                () -> submit(AMOUNT, ZERO));

        verifyNoInteractions(
                bookingFacade,
                financialSnapshotService);
    }

    @Test
    void restoresSecurityContextAfterSuccessfulValidation() {

        submit(AMOUNT, ZERO);

        assertNull(
                SecurityContextHolder.getContext()
                        .getAuthentication());
    }

    @Test
    void restoresSecurityContextAfterValidationFailure() {

        assertThrows(
                IllegalArgumentException.class,
                () -> submit(money("5000"), ZERO));

        assertNull(
                SecurityContextHolder.getContext()
                        .getAuthentication());
    }

    private BookingCancellationSettlement submit(
            BigDecimal refund,
            BigDecimal penalty) {

        return service.validateNewSettlement(
                BOOKING_ID,
                refund,
                penalty,
                KEY);
    }

    private void configureCancellation(
            BookingParty party,
            long hoursBeforeStart) {

        BookingStatus status = party == BookingParty.CUSTOMER
                ? BookingStatus.CANCELLED_BY_CUSTOMER
                : BookingStatus.CANCELLED_BY_PROVIDER;

        Instant slotStart = CANCELLED_AT.plus(
                hoursBeforeStart, ChronoUnit.HOURS);

        when(bookingFacade.getCancellationInfo(BOOKING_ID))
                .thenReturn(new BookingCancellationInfo(
                        BOOKING_ID,
                        status,
                        true,
                        party,
                        BookingStatus.CONFIRMED,
                        CANCELLED_AT,
                        true,
                        false));

        when(bookingFacade.getBookingParticipants(BOOKING_ID))
                .thenReturn(new BookingParticipants(
                        BOOKING_ID,
                        null,
                        "listing-001",
                        CUSTOMER,
                        PROVIDER,
                        status,
                        slotStart,
                        slotStart.plus(1, ChronoUnit.HOURS)));

        when(bookingFacade.getPaymentSnapshot(BOOKING_ID))
                .thenReturn(new BookingPaymentSnapshot(
                        BOOKING_ID,
                        "BK-001",
                        CUSTOMER,
                        PROVIDER,
                        "listing-001",
                        status,
                        AMOUNT,
                        "LKR",
                        new BigDecimal("10"),
                        CANCELLED_AT.minus(3, ChronoUnit.DAYS),
                        CANCELLED_AT.minus(2, ChronoUnit.DAYS),
                        CANCELLED_AT.minus(1, ChronoUnit.DAYS)));
    }

    private void configureFinancialSnapshot(
            String customerId,
            String providerId,
            String currency,
            PaymentStatus status,
            BigDecimal amount,
            BigDecimal refundedAmount) {

        when(financialSnapshotService.getSnapshot(BOOKING_ID))
                .thenReturn(
                        new BookingFinancialSnapshotService.FinancialSnapshot(
                                "payment-001",
                                BOOKING_ID,
                                customerId,
                                providerId,
                                currency,
                                status,
                                amount,
                                COMMISSION,
                                amount.subtract(COMMISSION),
                                refundedAmount));
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value).setScale(2);
    }
}