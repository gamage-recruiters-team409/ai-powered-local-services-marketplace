package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;

class AdminCommissionReportingServiceTest {

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant RECOGNIZED_AT = Instant.parse("2026-11-15T10:00:00Z");

    private MongoTemplate mongoTemplate;
    private ProviderItemizedEarningsService itemizedEarningsService;
    private AdminCommissionReportingService service;

    @BeforeEach
    void setUp() {

        mongoTemplate = mock(MongoTemplate.class);

        itemizedEarningsService = mock(ProviderItemizedEarningsService.class);

        service = new AdminCommissionReportingService(
                mongoTemplate, itemizedEarningsService);
    }

    @Test
    void returnsZeroForEmptyRecognitionPeriod() {

        stubEntries(List.of());

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(0L, result.recognizedPaymentCount());
        assertEquals(money("0.00"), result.amount());
        assertEquals("LKR", result.currency());

        verifyNoInteractions(itemizedEarningsService);
    }

    @Test
    void returnsRecognizedCommissionForSingleProvider() {

        var entry = recognition("payment-1", "provider-1");

        stubEntries(List.of(entry));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(entry)))
                .thenReturn(money("100.00"));

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("100.00"), result.amount());
        assertEquals("LKR", result.currency());
    }

    @Test
    void aggregatesCommissionAcrossMultipleProviders() {

        var first = recognition("payment-1", "provider-1");
        var second = recognition("payment-2", "provider-1");
        var third = recognition("payment-3", "provider-2");

        stubEntries(List.of(first, second, third));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(first, second)))
                .thenReturn(money("150.25"));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-2", List.of(third)))
                .thenReturn(money("75.10"));

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(3L, result.recognizedPaymentCount());
        assertEquals(money("225.35"), result.amount());

        verify(itemizedEarningsService, times(2))
                .calculateTotalCommissionDeducted(
                        anyString(), anyList());
    }

    @Test
    void usesExistingRefundAdjustedCommissionCalculation() {

        var entry = recognition("payment-1", "provider-1");

        stubEntries(List.of(entry));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(entry)))
                .thenReturn(money("50.00"));

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(money("50.00"), result.amount());

        verify(itemizedEarningsService)
                .calculateTotalCommissionDeducted(
                        "provider-1", List.of(entry));
    }

    @Test
    void supportsZeroRetainedCommissionAfterFullRefund() {

        var entry = recognition("payment-1", "provider-1");

        stubEntries(List.of(entry));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(entry)))
                .thenReturn(money("0.00"));

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(1L, result.recognizedPaymentCount());
        assertEquals(money("0.00"), result.amount());
    }

    @Test
    void queriesOnlyRecognitionEventsWithinRequestedInterval() {

        stubEntries(List.of());

        service.getRecognizedCommission(FROM, TO);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate)
                .stream(captor.capture(), eq(EarningsLedgerEntry.class));

        Document criteria = captor.getValue().getQueryObject();

        assertEquals("LKR", criteria.get("currency"));

        assertEquals(
                EarningsLedgerEventType.EARNING_PENDING,
                criteria.get("eventType"));

        Document dates = criteria.get("createdAt", Document.class);

        assertEquals(FROM, dates.get("$gte"));
        assertEquals(TO, dates.get("$lt"));
    }

    @Test
    void rejectsDuplicateRecognitionForSamePayment() {

        var entry = recognition("payment-1", "provider-1");

        stubEntries(List.of(entry, entry));

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));

        verifyNoInteractions(itemizedEarningsService);
    }

    @Test
    void rejectsDuplicatePaymentAcrossDifferentProviders() {

        var first = recognition("payment-1", "provider-1");
        var second = recognition("payment-1", "provider-2");

        stubEntries(List.of(first, second));

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));

        verifyNoInteractions(itemizedEarningsService);
    }

    @Test
    void rejectsNonRecognitionLedgerEvent() {

        var entry = recognition("payment-1", "provider-1");

        entry.setEventType(EarningsLedgerEventType.EARNING_AVAILABLE);

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsUnsupportedCurrency() {

        var entry = recognition("payment-1", "provider-1");

        entry.setCurrency("USD");

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsInvalidRecognitionEventKey() {

        var entry = recognition("payment-1", "provider-1");

        entry.setEventKey("earning-pending:another-payment");

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsMissingProviderIdentifier() {

        var entry = recognition("payment-1", "provider-1");

        entry.setProviderId(null);

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsMissingPaymentIdentifier() {

        var entry = recognition("payment-1", "provider-1");

        entry.setPaymentId(null);

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsMissingBookingIdentifier() {

        var entry = recognition("payment-1", "provider-1");

        entry.setBookingId(null);

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsMissingRecognitionTimestamp() {

        var entry = recognition("payment-1", "provider-1");

        entry.setCreatedAt(null);

        assertInvalidRecognition(entry);
    }

    @Test
    void rejectsNegativeCommissionResult() {

        assertInvalidCommission(money("-0.01"));
    }

    @Test
    void rejectsExcessiveCommissionPrecision() {

        assertInvalidCommission(money("10.001"));
    }

    @Test
    void rejectsNullCommissionResult() {

        assertInvalidCommission(null);
    }

    @Test
    void propagatesFinancialCalculationFailure() {

        var entry = recognition("payment-1", "provider-1");

        stubEntries(List.of(entry));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(entry)))
                .thenThrow(new IllegalStateException(
                        "Inconsistent financial records"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));
    }

    @Test
    void rejectsNullStartDate() {

        assertThrows(
                NullPointerException.class,
                () -> service.getRecognizedCommission(null, TO));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsNullEndDate() {

        assertThrows(
                NullPointerException.class,
                () -> service.getRecognizedCommission(FROM, null));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsEqualDateBoundaries() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getRecognizedCommission(FROM, FROM));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsReversedDateBoundaries() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getRecognizedCommission(TO, FROM));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsMissingMongoTemplate() {

        assertThrows(
                NullPointerException.class,
                () -> new AdminCommissionReportingService(
                        null, itemizedEarningsService));
    }

    @Test
    void rejectsMissingItemizedEarningsService() {

        assertThrows(
                NullPointerException.class,
                () -> new AdminCommissionReportingService(
                        mongoTemplate, null));
    }

    @Test
    void processesLargeRecognitionSetsInBoundedBatches() {

        List<EarningsLedgerEntry> entries = new ArrayList<>();

        for (int i = 0; i < 205; i++) {
            entries.add(recognition(
                    String.format("payment-%03d", i),
                    "provider-1"));
        }

        stubEntries(entries);

        List<Integer> batchSizes = new ArrayList<>();

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                eq("provider-1"), anyList()))
                .thenAnswer(invocation -> {

                    List<EarningsLedgerEntry> batch =
                            invocation.getArgument(1);

                    batchSizes.add(batch.size());

                    return money("10.00")
                            .multiply(BigDecimal.valueOf(batch.size()));
                });

        var result = service.getRecognizedCommission(FROM, TO);

        assertEquals(205L, result.recognizedPaymentCount());
        assertEquals(money("2050.00"), result.amount());
        assertEquals(List.of(100, 100, 5), batchSizes);
    }

    @Test
    void rejectsDuplicateRecognitionAcrossBatchBoundary() {

        List<EarningsLedgerEntry> entries = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            entries.add(recognition(
                    String.format("payment-%03d", i),
                    "provider-1"));
        }

        entries.add(entries.get(99));

        stubEntries(entries);

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                eq("provider-1"), anyList()))
                .thenReturn(money("1000.00"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));
    }

    @Test
    void closesRecognitionStreamWhenCalculationFails() {

        AtomicBoolean closed = new AtomicBoolean(false);

        var entry = recognition("payment-1", "provider-1");

        when(mongoTemplate.stream(
                any(Query.class), eq(EarningsLedgerEntry.class)))
                .thenReturn(List.of(entry).stream()
                        .onClose(() -> closed.set(true)));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(entry)))
                .thenThrow(new IllegalStateException(
                        "Financial calculation failed"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));

        assertTrue(closed.get());
    }

    private void stubEntries(List<EarningsLedgerEntry> entries) {

        when(mongoTemplate.stream(
                any(Query.class), eq(EarningsLedgerEntry.class)))
                .thenAnswer(invocation -> entries.stream());
    }

    private void assertInvalidRecognition(
            EarningsLedgerEntry entry) {

        stubEntries(List.of(entry));

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));

        verifyNoInteractions(itemizedEarningsService);
    }

    private void assertInvalidCommission(BigDecimal commission) {

        var entry = recognition("payment-1", "provider-1");

        stubEntries(List.of(entry));

        when(itemizedEarningsService.calculateTotalCommissionDeducted(
                "provider-1", List.of(entry)))
                .thenReturn(commission);

        assertThrows(
                IllegalStateException.class,
                () -> service.getRecognizedCommission(FROM, TO));
    }

    private EarningsLedgerEntry recognition(
            String paymentId,
            String providerId) {

        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setPaymentId(paymentId);
        entry.setBookingId("booking-" + paymentId);
        entry.setProviderId(providerId);
        entry.setEventKey("earning-pending:" + paymentId);
        entry.setEventType(EarningsLedgerEventType.EARNING_PENDING);
        entry.setCurrency("LKR");
        entry.setAmount(money("900.00"));
        entry.setCreatedAt(RECOGNIZED_AT);

        return entry;
    }

    private BigDecimal money(String value) {

        return new BigDecimal(value);
    }
}