package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;

class BookingCancellationSettlementServiceTest {

    private static final String BOOKING_ID = "booking-001";
    private static final String KEY = "cancel-booking-001";

    private static final BigDecimal REFUND = new BigDecimal("10000.00");

    private static final BigDecimal PENALTY = new BigDecimal("3000.00");

    private BookingCancellationSettlementRepository repository;

    private BookingCancellationValidationService validationService;

    private BookingCancellationSettlementService service;

    @BeforeEach
    void setUp() {

        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();

        repository = mock(
                BookingCancellationSettlementRepository.class);

        validationService = mock(
                BookingCancellationValidationService.class);

        service = new BookingCancellationSettlementService(
                repository, validationService);
    }

    @AfterEach
    void cleanUp() {

        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();

        TransactionSynchronizationManager
                .setActualTransactionActive(false);
    }

    @Test
    void acceptsAndPersistsNewSettlement() {

        BookingCancellationSettlement candidate = settlement();

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        when(validationService.validateNewSettlement(
                BOOKING_ID, REFUND, PENALTY, KEY))
                .thenReturn(candidate);

        when(repository.insert(candidate))
                .thenReturn(candidate);

        BookingCancellationSettlement result = submit();

        assertSame(candidate, result);

        assertEquals(
                BookingCancellationSettlementStatus.PENDING,
                result.getStatus());

        verify(repository).insert(candidate);
        verify(repository, never()).save(any());
    }

    @Test
    void retriesReuseExistingSettlementWithoutRecalculatingPolicy() {

        BookingCancellationSettlement existing = settlement();

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(existing));

        assertSame(existing, submit());

        verifyNoInteractions(validationService);
        verify(repository, never()).insert(
                any(BookingCancellationSettlement.class));
    }

    @Test
    void acceptsEquivalentMonetaryScales() {

        BookingCancellationSettlement existing = settlement();

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(existing));

        assertSame(existing, service.settleBookingCancellation(
                BOOKING_ID,
                new BigDecimal("10000"),
                new BigDecimal("3000.000"),
                KEY));

        verifyNoInteractions(validationService);
    }

    @Test
    void rejectsConflictingRefundOnRetry() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(settlement()));

        assertThrows(IllegalStateException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID,
                        new BigDecimal("5000.00"),
                        PENALTY,
                        KEY));

        verifyNoInteractions(validationService);
    }

    @Test
    void rejectsConflictingPenaltyOnRetry() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.of(settlement()));

        assertThrows(IllegalStateException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID,
                        REFUND,
                        new BigDecimal("2000.00"),
                        KEY));

        verifyNoInteractions(validationService);
    }

    @Test
    void recoversConcurrentDuplicateInsert() {

        BookingCancellationSettlement candidate = settlement();
        BookingCancellationSettlement committed = settlement();

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(committed));

        when(validationService.validateNewSettlement(
                BOOKING_ID, REFUND, PENALTY, KEY))
                .thenReturn(candidate);

        when(repository.insert(candidate))
                .thenThrow(new DuplicateKeyException("Duplicate booking"));

        assertSame(committed, submit());

        verify(repository, times(2)).findById(BOOKING_ID);
        verify(repository).insert(candidate);
    }

    @Test
    void propagatesDuplicateFailureWhenNoSettlementExists() {

        BookingCancellationSettlement candidate = settlement();

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        when(validationService.validateNewSettlement(
                BOOKING_ID, REFUND, PENALTY, KEY))
                .thenReturn(candidate);

        when(repository.insert(candidate))
                .thenThrow(new DuplicateKeyException("Duplicate key"));

        assertThrows(DuplicateKeyException.class, this::submit);
    }

    @Test
    void rejectsInvalidIdempotencyKey() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID, REFUND, PENALTY, "wrong-key"));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsMissingBookingId() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        null, REFUND, PENALTY, KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsBlankBookingId() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        " ", REFUND, PENALTY, KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsMissingRefundAmount() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID, null, PENALTY, KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsMissingPenaltyAmount() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID, REFUND, null, KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsNegativeRefundAmount() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID,
                        new BigDecimal("-1.00"),
                        PENALTY,
                        KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsNegativePenaltyAmount() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID,
                        REFUND,
                        new BigDecimal("-1.00"),
                        KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsInvalidRefundPrecision() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID,
                        new BigDecimal("100.001"),
                        PENALTY,
                        KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsInvalidPenaltyPrecision() {

        assertThrows(IllegalArgumentException.class,
                () -> service.settleBookingCancellation(
                        BOOKING_ID,
                        REFUND,
                        new BigDecimal("30.001"),
                        KEY));

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsAuthenticatedCaller() {

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "customer-001", "credentials"));

        assertThrows(IllegalStateException.class, this::submit);

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void rejectsActiveTransaction() {

        TransactionSynchronizationManager
                .setActualTransactionActive(true);

        assertThrows(IllegalStateException.class, this::submit);

        verifyNoInteractions(repository, validationService);
    }

    @Test
    void validationFailureDoesNotPersistSettlement() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        when(validationService.validateNewSettlement(
                BOOKING_ID, REFUND, PENALTY, KEY))
                .thenThrow(new IllegalStateException(
                        "Invalid cancellation"));

        assertThrows(IllegalStateException.class, this::submit);

        verify(repository, never()).insert(
                any(BookingCancellationSettlement.class));
    }

    @Test
    void rejectsMissingValidatedSettlement() {

        when(repository.findById(BOOKING_ID))
                .thenReturn(Optional.empty());

        when(validationService.validateNewSettlement(
                BOOKING_ID, REFUND, PENALTY, KEY))
                .thenReturn(null);

        assertThrows(NullPointerException.class, this::submit);

        verify(repository, never()).insert(
                any(BookingCancellationSettlement.class));
    }

    @Test
    void rejectsMissingRepositoryDependency() {

        assertThrows(NullPointerException.class,
                () -> new BookingCancellationSettlementService(
                        null, validationService));
    }

    @Test
    void rejectsMissingValidationDependency() {

        assertThrows(NullPointerException.class,
                () -> new BookingCancellationSettlementService(
                        repository, null));
    }

    private BookingCancellationSettlement submit() {

        return service.settleBookingCancellation(
                BOOKING_ID, REFUND, PENALTY, KEY);
    }

    private BookingCancellationSettlement settlement() {

        return new BookingCancellationSettlement(
                BOOKING_ID,
                KEY,
                "payment-001",
                "customer-001",
                "provider-001",
                "LKR",
                BookingParty.PROVIDER,
                Instant.parse("2026-11-30T10:00:00Z"),
                new BigDecimal("10000.00"),
                new BigDecimal("1000.00"),
                100,
                REFUND,
                30,
                PENALTY,
                Instant.parse("2026-11-30T10:01:00Z"));
    }
}