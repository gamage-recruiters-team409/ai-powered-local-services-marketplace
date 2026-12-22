package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutAllocationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutRepository;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

/**
 * Verifies provider ownership, payout allocation reconciliation,
 * ledger evidence and statement download eligibility.
 */
class ProviderPayoutStatementServiceTest {

    private static final String PROVIDER_ID = "provider-1";
    private static final String PAYOUT_ID = "payout-1";
    private static final String PAYMENT_ID = "payment-1";
    private static final String BOOKING_ID = "booking-1";
    private static final String CURRENCY = "LKR";

    private static final BigDecimal AMOUNT = new BigDecimal("7500.50");

    private PayoutRepository payoutRepository;
    private PayoutAllocationRepository allocationRepository;
    private EarningsLedgerRepository ledgerRepository;
    private ProviderProfileRepository providerProfiles;

    private ProviderPayoutStatementService service;

    @BeforeEach
    void setUp() {
        payoutRepository = mock(PayoutRepository.class);
        allocationRepository = mock(PayoutAllocationRepository.class);
        ledgerRepository = mock(EarningsLedgerRepository.class);
        providerProfiles = mock(ProviderProfileRepository.class);

        service = new ProviderPayoutStatementService(
                payoutRepository,
                allocationRepository,
                ledgerRepository,
                providerProfiles);

        when(providerProfiles.findByUserId(PROVIDER_ID))
                .thenReturn(Optional.of(mock(ProviderProfile.class)));
    }

    @ParameterizedTest
    @EnumSource(PayoutStatus.class)
    void returnsVerifiedStatementForEveryPayoutStatus(
            PayoutStatus status) {

        prepareStatement(status);

        var statement = service.getStatement(
                PROVIDER_ID, PAYOUT_ID);

        assertEquals(PAYOUT_ID, statement.payoutId());
        assertEquals(PROVIDER_ID, statement.providerId());
        assertEquals("MANUAL", statement.payoutType());
        assertEquals(CURRENCY, statement.currency());
        assertEquals(status, statement.status());
        assertEquals(AMOUNT, statement.requestedAmount());
        assertEquals(AMOUNT, statement.totalAllocatedAmount());

        assertEquals(1, statement.allocations().size());

        var item = statement.allocations().get(0);

        assertEquals(BOOKING_ID, item.bookingId());
        assertEquals(PAYMENT_ID, item.paymentId());
        assertEquals(AMOUNT, item.allocatedAmount());

        switch (status) {
            case PAID -> {
                assertEquals(AMOUNT, statement.paidAmount());
                assertNotNull(statement.paidAt());
                assertTrue(statement.downloadAvailable());
            }
            case FAILED -> {
                assertEquals(
                        new BigDecimal("0.00"),
                        statement.paidAmount());

                assertFalse(statement.downloadAvailable());
                assertNull(statement.paidAt());
            }
            case PENDING, PROCESSING -> {
                assertNull(statement.paidAmount());
                assertNull(statement.paidAt());
                assertFalse(statement.downloadAvailable());
            }
        }
    }

    @Test
    void allowsDownloadForVerifiedPaidPayout() {
        prepareStatement(PayoutStatus.PAID);

        var statement = service.getDownloadableStatement(
                PROVIDER_ID, PAYOUT_ID);

        assertTrue(statement.downloadAvailable());
        assertEquals(AMOUNT, statement.paidAmount());
    }

    @ParameterizedTest
    @EnumSource(value = PayoutStatus.class, names = "PAID", mode = EnumSource.Mode.EXCLUDE)
    void rejectsDownloadForNonPaidPayout(PayoutStatus status) {
        prepareStatement(status);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getDownloadableStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
    }

    @Test
    void rejectsUnauthenticatedAccess() {
        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getStatement(null, PAYOUT_ID));

        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatus());

        verifyNoInteractions(
                payoutRepository,
                allocationRepository,
                ledgerRepository,
                providerProfiles);
    }

    @Test
    void rejectsMissingProviderProfile() {
        when(providerProfiles.findByUserId(PROVIDER_ID))
                .thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());

        verifyNoInteractions(
                payoutRepository,
                allocationRepository,
                ledgerRepository);
    }

    @Test
    void rejectsMissingPayout() {
        when(payoutRepository.findById(PAYOUT_ID))
                .thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());

        verifyNoInteractions(
                allocationRepository, ledgerRepository);
    }

    @Test
    void rejectsAnotherProvidersPayout() {
        Payout payout = createPayout(PayoutStatus.PAID);

        ReflectionTestUtils.setField(
                payout, "providerId", "another-provider");

        when(payoutRepository.findById(PAYOUT_ID))
                .thenReturn(Optional.of(payout));

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());

        verifyNoInteractions(
                allocationRepository, ledgerRepository);
    }

    @Test
    void rejectsForeignPayoutPdfDownload() {
        Payout payout = createPayout(PayoutStatus.PAID);

        ReflectionTestUtils.setField(
                payout, "providerId", "another-provider");

        when(payoutRepository.findById(PAYOUT_ID))
                .thenReturn(Optional.of(payout));

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getDownloadableStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());

        verifyNoInteractions(
                allocationRepository, ledgerRepository);
    }

    @Test
    void rejectsMissingAllocations() {
        prepareStatement(PayoutStatus.PAID);

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of());

        assertIncompleteStatement();
    }

    @Test
    void rejectsAllocationOwnedByAnotherProvider() {
        prepareStatement(PayoutStatus.PAID);

        PayoutAllocation foreignAllocation = new PayoutAllocation(
                PAYOUT_ID,
                "another-provider",
                PAYMENT_ID,
                BOOKING_ID,
                AMOUNT,
                CURRENCY);

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of(foreignAllocation));

        assertIncompleteStatement();
    }

    @Test
    void rejectsAllocationCurrencyMismatch() {
        prepareStatement(PayoutStatus.PAID);

        PayoutAllocation allocation = createAllocation(PAYMENT_ID, BOOKING_ID, AMOUNT);

        ReflectionTestUtils.setField(
                allocation, "currency", "USD");

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of(allocation));

        assertIncompleteStatement();
    }

    @Test
    void rejectsAllocationTotalMismatch() {
        prepareStatement(PayoutStatus.PAID);

        PayoutAllocation allocation = createAllocation(
                PAYMENT_ID,
                BOOKING_ID,
                new BigDecimal("5000.00"));

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of(allocation));

        stubEvidence(
                allocation,
                EarningsLedgerEventType.PAYOUT_RESERVE,
                1L);

        stubEvidence(
                allocation,
                EarningsLedgerEventType.PAYOUT_SETTLE,
                2L);

        assertIncompleteStatement();
    }

    @Test
    void rejectsDuplicateAllocations() {
        prepareStatement(PayoutStatus.PAID);

        PayoutAllocation allocation = createAllocation(PAYMENT_ID, BOOKING_ID, AMOUNT);

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of(allocation, allocation));

        assertIncompleteStatement();
    }

    @Test
    void rejectsMissingReservationEvidence() {
        prepareStatement(PayoutStatus.PENDING);

        when(ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_RESERVE,
                        PAYMENT_ID, BOOKING_ID)))
                .thenReturn(Optional.empty());

        assertIncompleteStatement();
    }

    @Test
    void rejectsPaidPayoutWithoutSettlementEvidence() {
        prepareStatement(PayoutStatus.PAID);

        when(ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_SETTLE,
                        PAYMENT_ID, BOOKING_ID)))
                .thenReturn(Optional.empty());

        assertIncompleteStatement();

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getDownloadableStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
    }

    @Test
    void rejectsFailedPayoutWithoutReleaseEvidence() {
        prepareStatement(PayoutStatus.FAILED);

        when(ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_RELEASE,
                        PAYMENT_ID, BOOKING_ID)))
                .thenReturn(Optional.empty());

        assertIncompleteStatement();
    }

    @Test
    void rejectsLedgerAmountMismatch() {
        prepareStatement(PayoutStatus.PAID);

        var evidence = ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_SETTLE,
                        PAYMENT_ID, BOOKING_ID))
                .orElseThrow();

        evidence.setAmount(new BigDecimal("1.00"));

        assertIncompleteStatement();
    }

    @Test
    void rejectsLedgerProviderMismatch() {
        prepareStatement(PayoutStatus.PAID);

        var evidence = ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_SETTLE,
                        PAYMENT_ID, BOOKING_ID))
                .orElseThrow();

        evidence.setProviderId("another-provider");

        assertIncompleteStatement();
    }

    @Test
    void rejectsLedgerEventTypeMismatch() {
        prepareStatement(PayoutStatus.PAID);

        var evidence = ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_SETTLE,
                        PAYMENT_ID, BOOKING_ID))
                .orElseThrow();

        evidence.setEventType(
                EarningsLedgerEventType.PAYOUT_RELEASE);

        assertIncompleteStatement();
    }

    @Test
    void rejectsLedgerWithoutPersistedSequence() {
        prepareStatement(PayoutStatus.PAID);

        var evidence = ledgerRepository.findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_SETTLE,
                        PAYMENT_ID, BOOKING_ID))
                .orElseThrow();

        evidence.setSequenceNumber(null);

        assertIncompleteStatement();
    }

    @Test
    void rejectsPaidPayoutWithoutPaidTimestamp() {
        prepareStatement(PayoutStatus.PAID);

        Payout payout = payoutRepository
                .findById(PAYOUT_ID).orElseThrow();

        ReflectionTestUtils.setField(payout, "paidAt", null);

        assertIncompleteStatement();
    }

    @Test
    void rejectsPaidPayoutWithoutTransferReference() {
        prepareStatement(PayoutStatus.PAID);

        Payout payout = payoutRepository
                .findById(PAYOUT_ID).orElseThrow();

        ReflectionTestUtils.setField(
                payout, "transferReference", null);

        assertIncompleteStatement();
    }

    @Test
    void reconcilesMultiplePartialAllocationsExactly() {
        prepareStatement(PayoutStatus.PAID);

        PayoutAllocation first = createAllocation(
                "payment-1",
                "booking-1",
                new BigDecimal("2500.10"));

        PayoutAllocation second = createAllocation(
                "payment-2",
                "booking-2",
                new BigDecimal("5000.40"));

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of(second, first));

        stubEvidence(
                first, EarningsLedgerEventType.PAYOUT_RESERVE, 1L);

        stubEvidence(
                second, EarningsLedgerEventType.PAYOUT_RESERVE, 2L);

        stubEvidence(
                first, EarningsLedgerEventType.PAYOUT_SETTLE, 3L);

        stubEvidence(
                second, EarningsLedgerEventType.PAYOUT_SETTLE, 4L);

        var statement = service.getStatement(
                PROVIDER_ID, PAYOUT_ID);

        assertEquals(AMOUNT, statement.totalAllocatedAmount());
        assertEquals(AMOUNT, statement.paidAmount());

        assertEquals(2, statement.allocations().size());

        assertEquals(
                "booking-1",
                statement.allocations().get(0).bookingId());

        assertEquals(
                new BigDecimal("2500.10"),
                statement.allocations().get(0).allocatedAmount());

        assertEquals(
                new BigDecimal("5000.40"),
                statement.allocations().get(1).allocatedAmount());
    }

    @Test
    void statementRetrievalDoesNotWriteFinancialRecords() {
        prepareStatement(PayoutStatus.PAID);

        clearInvocations(
                payoutRepository,
                allocationRepository,
                ledgerRepository,
                providerProfiles);

        service.getDownloadableStatement(
                PROVIDER_ID, PAYOUT_ID);

        verify(providerProfiles).findByUserId(PROVIDER_ID);
        verify(payoutRepository).findById(PAYOUT_ID);

        verify(allocationRepository)
                .findByPayoutId(PAYOUT_ID);

        verify(ledgerRepository).findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_RESERVE,
                        PAYMENT_ID, BOOKING_ID));

        verify(ledgerRepository).findByEventKey(
                eventKey(EarningsLedgerEventType.PAYOUT_SETTLE,
                        PAYMENT_ID, BOOKING_ID));

        verifyNoMoreInteractions(
                payoutRepository,
                allocationRepository,
                ledgerRepository,
                providerProfiles);
    }

    private void prepareStatement(PayoutStatus status) {
        Payout payout = createPayout(status);

        PayoutAllocation allocation = createAllocation(PAYMENT_ID, BOOKING_ID, AMOUNT);

        when(payoutRepository.findById(PAYOUT_ID))
                .thenReturn(Optional.of(payout));

        when(allocationRepository.findByPayoutId(PAYOUT_ID))
                .thenReturn(List.of(allocation));

        stubEvidence(
                allocation,
                EarningsLedgerEventType.PAYOUT_RESERVE,
                1L);

        if (status == PayoutStatus.PAID) {
            stubEvidence(
                    allocation,
                    EarningsLedgerEventType.PAYOUT_SETTLE,
                    2L);
        }

        if (status == PayoutStatus.FAILED) {
            stubEvidence(
                    allocation,
                    EarningsLedgerEventType.PAYOUT_RELEASE,
                    2L);
        }
    }

    private Payout createPayout(PayoutStatus status) {
        Payout payout = new Payout(
                "request-1",
                PROVIDER_ID,
                AMOUNT,
                CURRENCY);

        ReflectionTestUtils.setField(
                payout, "id", PAYOUT_ID);

        if (status != PayoutStatus.PENDING) {
            payout.markProcessing("finance-admin");
        }

        if (status == PayoutStatus.PAID) {
            payout.markPaid(
                    "finance-admin", "transfer-1");
        }

        if (status == PayoutStatus.FAILED) {
            payout.markFailed(
                    "finance-admin", "Transfer unsuccessful");
        }

        return payout;
    }

    private PayoutAllocation createAllocation(
            String paymentId,
            String bookingId,
            BigDecimal amount) {

        return new PayoutAllocation(
                PAYOUT_ID,
                PROVIDER_ID,
                paymentId,
                bookingId,
                amount,
                CURRENCY);
    }

    private void stubEvidence(
            PayoutAllocation allocation,
            EarningsLedgerEventType eventType,
            long sequenceNumber) {

        String key = eventKey(
                eventType,
                allocation.getPaymentId(),
                allocation.getBookingId());

        EarningsLedgerEntry evidence = new EarningsLedgerEntry();

        evidence.setEventKey(key);
        evidence.setProviderId(PROVIDER_ID);
        evidence.setPaymentId(allocation.getPaymentId());
        evidence.setBookingId(allocation.getBookingId());
        evidence.setCurrency(CURRENCY);
        evidence.setAmount(allocation.getAmount());
        evidence.setEventType(eventType);
        evidence.setSequenceNumber(sequenceNumber);
        evidence.setCreatedAt(Instant.now());

        when(ledgerRepository.findByEventKey(key))
                .thenReturn(Optional.of(evidence));
    }

    private String eventKey(
            EarningsLedgerEventType eventType,
            String paymentId,
            String bookingId) {

        return eventType.name()
                + ":" + PAYOUT_ID
                + ":" + paymentId
                + ":" + bookingId;
    }

    private void assertIncompleteStatement() {
        ApiException error = assertThrows(
                ApiException.class,
                () -> service.getStatement(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
    }
}