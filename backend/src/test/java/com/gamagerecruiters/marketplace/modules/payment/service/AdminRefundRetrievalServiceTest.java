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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;

/**
 * Verifies read-only administrative refund queries, pagination,
 * global summary counts and persisted record validation.
 */
class AdminRefundRetrievalServiceTest {

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private MongoTemplate mongoTemplate;
    private RefundOperationRepository refundRepository;
    private AdminRefundRetrievalService service;

    @BeforeEach
    void setUp() {

        mongoTemplate = mock(MongoTemplate.class);
        refundRepository = mock(RefundOperationRepository.class);

        service = new AdminRefundRetrievalService(
                mongoTemplate,
                refundRepository);
    }

    @Test
    void returnsEmptyRefundPage() {

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of());

        var result = service.getRefunds(
                null, null, null, null, 0, 10);

        assertTrue(result.content().isEmpty());
        assertEquals(0L, result.totalElements());
        assertEquals(0, result.totalPages());
        assertEquals(0, result.page());
        assertEquals(10, result.size());

        assertEquals(0L, result.summary().processingRefunds());
        assertEquals(0L, result.summary().completedRefunds());
        assertEquals(0L, result.summary().failedRefunds());

        verifyNoInteractions(refundRepository);
    }

    @Test
    void mapsPersistedRefundWithoutChangingFinancialState() {

        RefundOperation refund = refund(RefundStatus.PROCESSING);

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of(refund));

        var result = service.getRefunds(
                null, null, null, null, 0, 10);

        assertEquals(1L, result.totalElements());

        var row = result.content().get(0);

        assertEquals("refund-1", row.refundId());
        assertEquals("payment-1", row.paymentId());
        assertEquals("booking-1", row.bookingId());
        assertEquals(new BigDecimal("4500.00"), row.amount());
        assertEquals("LKR", row.currency());
        assertEquals(RefundStatus.PROCESSING, row.status());
        assertNull(row.completedAt());

        verifyNoInteractions(refundRepository);
    }

    @ParameterizedTest
    @EnumSource(RefundStatus.class)
    void appliesActualRefundStatusFilter(RefundStatus status) {

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of());

        service.getRefunds(
                status, null, null, null, 0, 10);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(RefundOperation.class));

        assertEquals(
                status,
                captor.getValue().getQueryObject().get("status"));
    }

    @Test
    void appliesExactReferenceSearchAndDateRange() {

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of());

        service.getRefunds(
                RefundStatus.SUCCEEDED,
                " booking-1 ",
                FROM,
                TO,
                0,
                10);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(RefundOperation.class));

        var query = captor.getValue().getQueryObject();

        assertTrue(query.containsKey("$or"));

        String search = query.get("$or").toString();

        assertTrue(search.contains("id"));
        assertTrue(search.contains("bookingId"));
        assertTrue(search.contains("paymentId"));
        assertTrue(search.contains("booking-1"));

        var dates = (org.bson.Document) query.get("createdAt");

        assertEquals(FROM, dates.get("$gte"));
        assertEquals(TO, dates.get("$lt"));
    }

    @Test
    void usesBoundedDeterministicPagination() {

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of());

        service.getRefunds(
                null, null, null, null, 2, 20);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(RefundOperation.class));

        Query query = captor.getValue();

        assertEquals(40L, query.getSkip());
        assertEquals(20, query.getLimit());

        assertEquals(-1, query.getSortObject().get("createdAt"));
        assertEquals(-1, query.getSortObject().get("id"));
    }

    @Test
    void summaryCountsAreIndependentOfListFilters() {

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of());

        when(mongoTemplate.count(
                any(Query.class), eq(RefundOperation.class)))
                .thenAnswer(invocation -> {

                    Query query = invocation.getArgument(0);

                    assertEquals(
                            1, query.getQueryObject().size());

                    RefundStatus status = (RefundStatus) query.getQueryObject().get("status");

                    return switch (status) {
                        case PROCESSING -> 3L;
                        case SUCCEEDED -> 8L;
                        case FAILED -> 2L;
                        case PENDING -> 4L;
                        case REQUIRES_RECONCILIATION -> 1L;
                    };
                });

        var result = service.getRefunds(
                RefundStatus.FAILED,
                "booking-1",
                FROM,
                TO,
                0,
                10);

        assertEquals(3L, result.summary().processingRefunds());
        assertEquals(8L, result.summary().completedRefunds());
        assertEquals(2L, result.summary().failedRefunds());
        assertEquals(4L, result.summary().pendingRefunds());
        assertEquals(1L, result.summary().reconciliationRequired());

        verify(mongoTemplate, times(5)).count(
                any(Query.class), eq(RefundOperation.class));
    }

    @ParameterizedTest
    @CsvSource({
            "-1,10",
            "0,0",
            "0,101",
            "10001,10"
    })
    void rejectsInvalidPagination(int page, int size) {

        assertThrows(ApiException.class, () -> service.getRefunds(
                null, null, null, null, page, size));

        verifyNoInteractions(mongoTemplate, refundRepository);
    }

    @Test
    void rejectsExcessiveSearchLength() {

        assertThrows(ApiException.class, () -> service.getRefunds(
                null, "x".repeat(129),
                null, null, 0, 10));

        verifyNoInteractions(mongoTemplate, refundRepository);
    }

    @Test
    void rejectsInvalidDateRanges() {

        assertThrows(ApiException.class, () -> service.getRefunds(
                null, null, TO, FROM, 0, 10));

        assertThrows(ApiException.class, () -> service.getRefunds(
                null, null, FROM, FROM, 0, 10));

        verifyNoInteractions(mongoTemplate, refundRepository);
    }

    @ParameterizedTest
    @EnumSource(RefundStatus.class)
    void retrievesPersistedRefundDetails(RefundStatus status) {

        RefundOperation refund = refund(status);

        when(refundRepository.findById("refund-1"))
                .thenReturn(Optional.of(refund));

        var result = service.getRefundDetails(" refund-1 ");

        assertEquals("refund-1", result.refundId());
        assertEquals(status, result.status());
        assertEquals(refund.getCompletedAt(), result.completedAt());

        verify(refundRepository).findById("refund-1");
        verifyNoMoreInteractions(refundRepository);
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsMissingRefund() {

        when(refundRepository.findById("missing"))
                .thenReturn(Optional.empty());

        assertThrows(ApiException.class, () -> service.getRefundDetails("missing"));
    }

    @Test
    void rejectsBlankRefundIdentifier() {

        assertThrows(ApiException.class, () -> service.getRefundDetails(" "));

        assertThrows(ApiException.class, () -> service.getRefundDetails(null));

        verifyNoInteractions(mongoTemplate, refundRepository);
    }

    @Test
    void rejectsInvalidPersistedRefundAmount() {

        RefundOperation refund = refund(RefundStatus.PROCESSING);

        ReflectionTestUtils.setField(
                refund, "amount", BigDecimal.ZERO);

        when(refundRepository.findById("refund-1"))
                .thenReturn(Optional.of(refund));

        assertThrows(ApiException.class, () -> service.getRefundDetails("refund-1"));
    }

    @Test
    void rejectsCompletedRefundWithoutCompletionTimestamp() {

        RefundOperation refund = refund(RefundStatus.SUCCEEDED);

        ReflectionTestUtils.setField(
                refund, "completedAt", null);

        when(refundRepository.findById("refund-1"))
                .thenReturn(Optional.of(refund));

        assertThrows(ApiException.class, () -> service.getRefundDetails("refund-1"));
    }

    @Test
    void rejectsInconsistentRefundInList() {

        RefundOperation refund = refund(RefundStatus.PROCESSING);

        ReflectionTestUtils.setField(
                refund, "paymentId", null);

        when(mongoTemplate.find(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(List.of(refund));

        assertThrows(ApiException.class, () -> service.getRefunds(
                null, null, null, null, 0, 10));

        verify(mongoTemplate, never()).count(
                any(Query.class), eq(RefundOperation.class));
    }

    private RefundOperation refund(RefundStatus status) {

        RefundOperation refund = new RefundOperation(
                "refund-key-1",
                "payment-1",
                "booking-1",
                null,
                new BigDecimal("4500.00"),
                "LKR");

        ReflectionTestUtils.setField(
                refund, "id", "refund-1");

        refund.setStatus(status);

        return refund;
    }
}