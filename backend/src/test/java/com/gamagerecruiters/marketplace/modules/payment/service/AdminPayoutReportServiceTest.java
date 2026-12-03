package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;

/**
 * Verifies payout reporting filters, pagination and financial record mapping.
 */
class AdminPayoutReportServiceTest {

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant CREATED_AT = Instant.parse("2026-11-10T10:00:00Z");

    private MongoTemplate mongoTemplate;
    private AdminPayoutReportService service;

    @BeforeEach
    void setUp() {

        mongoTemplate = mock(MongoTemplate.class);
        service = new AdminPayoutReportService(mongoTemplate);
    }

    @Test
    void rejectsMissingMongoTemplate() {

        assertThrows(
                NullPointerException.class,
                () -> new AdminPayoutReportService(null));
    }

    @Test
    void returnsEmptyReportWhenNoRecordsMatch() {

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenReturn(0L);

        when(mongoTemplate.find(any(Query.class), eq(Payout.class)))
                .thenReturn(List.of());

        Page<AdminPayoutReportRow> result = service.getReport(FROM, TO, 0, 10);

        assertTrue(result.isEmpty());
        assertEquals(0L, result.getTotalElements());
        assertEquals(0, result.getTotalPages());
        assertEquals(0, result.getNumber());
        assertEquals(10, result.getSize());
    }

    @Test
    void preservesPaginationMetadata() {

        Payout payout = validPayout("payout-1");

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenReturn(25L);

        when(mongoTemplate.find(any(Query.class), eq(Payout.class)))
                .thenReturn(List.of(payout));

        Page<AdminPayoutReportRow> result = service.getReport(FROM, TO, 1, 10);

        assertEquals(25L, result.getTotalElements());
        assertEquals(3, result.getTotalPages());
        assertEquals(1, result.getNumber());
        assertEquals(10, result.getSize());
        assertEquals(1, result.getNumberOfElements());
    }

    @Test
    void mapsPersistedPayoutValuesWithoutRecalculation() {

        Payout payout = validPayout("payout-1");

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenReturn(1L);

        when(mongoTemplate.find(any(Query.class), eq(Payout.class)))
                .thenReturn(List.of(payout));

        AdminPayoutReportRow row = service.getReport(FROM, TO, 0, 10)
                .getContent().get(0);

        assertEquals("payout-1", row.payoutId());
        assertEquals("provider-1", row.providerId());
        assertEquals(new BigDecimal("7500.50"), row.amount());
        assertEquals("LKR", row.currency());
        assertEquals(PayoutStatus.PENDING, row.status());
        assertEquals(CREATED_AT, row.createdAt());
        assertEquals(CREATED_AT, row.updatedAt());
        assertNull(row.paidAt());
        assertNull(row.transferReference());
    }

    @Test
    void usesIdenticalFiltersForCountAndPageQueries() {

        service.getReport(FROM, TO, 2, 10);

        ArgumentCaptor<Query> countCaptor = ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Query> pageCaptor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).count(
                countCaptor.capture(), eq(Payout.class));

        verify(mongoTemplate).find(
                pageCaptor.capture(), eq(Payout.class));

        Query countQuery = countCaptor.getValue();
        Query pageQuery = pageCaptor.getValue();

        Document expected = new Document("currency", "LKR")
                .append("createdAt",
                        new Document("$gte", FROM)
                                .append("$lt", TO));

        assertEquals(expected, countQuery.getQueryObject());

        assertEquals(
                countQuery.getQueryObject(),
                pageQuery.getQueryObject());

        assertEquals(0L, countQuery.getSkip());
        assertEquals(0, countQuery.getLimit());

        assertEquals(20L, pageQuery.getSkip());
        assertEquals(10, pageQuery.getLimit());
    }

    @Test
    void usesDeterministicDescendingSort() {

        service.getReport(FROM, TO, 0, 10);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(Payout.class));

        Document sort = captor.getValue().getSortObject();

        assertEquals(
                List.of("createdAt", "id"),
                List.copyOf(sort.keySet()));

        assertEquals(-1, sort.getInteger("createdAt"));
        assertEquals(-1, sort.getInteger("id"));
    }

    @Test
    void preservesReturnedRecordOrder() {

        Payout first = validPayout("payout-2");
        Payout second = validPayout("payout-1");

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenReturn(2L);

        when(mongoTemplate.find(any(Query.class), eq(Payout.class)))
                .thenReturn(List.of(first, second));

        List<String> ids = service.getReport(FROM, TO, 0, 10)
                .getContent()
                .stream()
                .map(AdminPayoutReportRow::payoutId)
                .toList();

        assertEquals(
                List.of("payout-2", "payout-1"), ids);
    }

    @Test
    void rejectsMissingStartDate() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(null, TO, 0, 10));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsMissingEndDate() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, null, 0, 10));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsEqualIntervalBoundaries() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, FROM, 0, 10));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsReversedInterval() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(TO, FROM, 0, 10));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsIntervalExceedingNinetyDays() {

        Instant end = FROM.plusSeconds(
                90L * 24 * 60 * 60 + 1);

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, end, 0, 10));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void acceptsExactlyNinetyDays() {

        Instant end = FROM.plusSeconds(
                90L * 24 * 60 * 60);

        assertDoesNotThrow(
                () -> service.getReport(FROM, end, 0, 10));

        verify(mongoTemplate).count(
                any(Query.class), eq(Payout.class));
    }

    @Test
    void rejectsNegativePage() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, TO, -1, 10));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsZeroPageSize() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, TO, 0, 0));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsNegativePageSize() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, TO, 0, -1));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsPageSizeExceedingMaximum() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, TO, 0, 101));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void acceptsMaximumPageSize() {

        assertDoesNotThrow(
                () -> service.getReport(FROM, TO, 0, 100));

        verify(mongoTemplate).find(
                any(Query.class), eq(Payout.class));
    }

    @Test
    void rejectsOffsetExceedingMaximum() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(FROM, TO, 1001, 100));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void acceptsExactMaximumOffset() {

        service.getReport(FROM, TO, 1000, 100);

        ArgumentCaptor<Query> captor = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).find(
                captor.capture(), eq(Payout.class));

        assertEquals(100000L, captor.getValue().getSkip());
    }

    @Test
    void rejectsLargePageWithoutIntegerOverflow() {

        assertThrows(
                ApiException.class,
                () -> service.getReport(
                        FROM, TO, Integer.MAX_VALUE, 100));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void rejectsInconsistentPersistedPayout() {

        Payout payout = validPayout("payout-1");

        when(payout.getAmount())
                .thenReturn(new BigDecimal("-100.00"));

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenReturn(1L);

        when(mongoTemplate.find(any(Query.class), eq(Payout.class)))
                .thenReturn(List.of(payout));

        assertThrows(
                IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));
    }

    @Test
    void propagatesDatabaseCountFailure() {

        IllegalStateException failure = new IllegalStateException("Database unavailable");

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenThrow(failure);

        IllegalStateException actual = assertThrows(
                IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));

        assertSame(failure, actual);

        verify(mongoTemplate, never()).find(
                any(Query.class), eq(Payout.class));
    }

    @Test
    void propagatesDatabaseReadFailure() {

        IllegalStateException failure = new IllegalStateException("Database read failed");

        when(mongoTemplate.count(any(Query.class), eq(Payout.class)))
                .thenReturn(1L);

        when(mongoTemplate.find(any(Query.class), eq(Payout.class)))
                .thenThrow(failure);

        IllegalStateException actual = assertThrows(
                IllegalStateException.class,
                () -> service.getReport(FROM, TO, 0, 10));

        assertSame(failure, actual);
    }

    private Payout validPayout(String id) {

        Payout payout = mock(Payout.class);

        when(payout.getId()).thenReturn(id);
        when(payout.getProviderId()).thenReturn("provider-1");
        when(payout.getAmount())
                .thenReturn(new BigDecimal("7500.50"));
        when(payout.getCurrency()).thenReturn("LKR");
        when(payout.getStatus()).thenReturn(PayoutStatus.PENDING);
        when(payout.getCreatedAt()).thenReturn(CREATED_AT);
        when(payout.getUpdatedAt()).thenReturn(CREATED_AT);

        return payout;
    }
}