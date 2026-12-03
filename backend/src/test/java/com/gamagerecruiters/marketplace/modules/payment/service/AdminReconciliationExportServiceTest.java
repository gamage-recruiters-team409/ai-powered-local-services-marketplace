package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;

/**
 * Verifies reconciliation archive contents, persisted financial values,
 * query boundaries and export resource ownership.
 */
@ExtendWith(MockitoExtension.class)
class AdminReconciliationExportServiceTest {

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");

    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant CREATED = Instant.parse("2026-11-25T10:00:00Z");

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private AdminTransactionReportService transactionReportService;

    private AdminReconciliationExportService service;

    @BeforeEach
    void setUp() {

        service = new AdminReconciliationExportService(
                mongoTemplate, transactionReportService);
    }

    @Test
    void exportsThreeCsvFilesForEmptyCollections() throws Exception {

        stubTransactionExport();

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.empty());

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.empty());

        Map<String, String> entries = exportArchive();

        assertEquals(
                List.of(
                        "transactions.csv",
                        "refunds.csv",
                        "payouts.csv"),
                List.copyOf(entries.keySet()));

        assertEquals(
                "transactionId,bookingId\r\n",
                entries.get("transactions.csv"));

        assertTrue(entries.get("refunds.csv")
                .startsWith("refundId,paymentId,bookingId,"));

        assertTrue(entries.get("payouts.csv")
                .startsWith("payoutId,providerId,amount,"));

        assertEquals(1, entries.get("refunds.csv").lines().count());
        assertEquals(1, entries.get("payouts.csv").lines().count());

        verify(transactionReportService)
                .exportCsv(eq(FROM), eq(TO), any(Writer.class), any(ReconciliationExportBudget.class));
    }

    @Test
    void exportsPersistedRefundAndPayoutValues() throws Exception {

        stubTransactionExport();

        RefundOperation refund = refundRecord();
        Payout payout = payoutRecord();

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.of(refund));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.of(payout));

        Map<String, String> entries = exportArchive();

        assertTrue(entries.get("refunds.csv").contains(
                "\"refund-001\",\"payment-001\",\"booking-001\","));

        assertTrue(entries.get("refunds.csv").contains(
                "4500.00,\"LKR\",\"SUCCEEDED\""));

        assertTrue(entries.get("refunds.csv").contains(
                "\"gateway-refund-001\""));

        assertTrue(entries.get("payouts.csv").contains(
                "\"payout-001\",\"provider-001\",7500.00"));

        assertTrue(entries.get("payouts.csv").contains(
                "\"LKR\",\"PAID\",\"transfer-001\""));
    }

    @Test
    void queriesAllRecordsWithinRequestedInterval() throws Exception {

        stubTransactionExport();

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.empty());

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.empty());

        exportArchive();

        ArgumentCaptor<Query> refundQuery = ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Query> payoutQuery = ArgumentCaptor.forClass(Query.class);

        verify(mongoTemplate).stream(
                refundQuery.capture(), eq(RefundOperation.class));

        verify(mongoTemplate).stream(
                payoutQuery.capture(), eq(Payout.class));

        for (Query query : List.of(
                refundQuery.getValue(),
                payoutQuery.getValue())) {

            assertEquals("LKR",
                    query.getQueryObject().get("currency"));

            var interval = query.getQueryObject()
                    .get("createdAt", org.bson.Document.class);

            assertEquals(FROM, interval.get("$gte"));
            assertEquals(TO, interval.get("$lt"));

            assertEquals(ReconciliationExportBudget.MAX_RECORDS + 1, query.getLimit());
            assertEquals(0L, query.getSkip());

            assertEquals(-1,
                    query.getSortObject().get("createdAt"));

            assertEquals(-1,
                    query.getSortObject().get("id"));
        }
    }

    @Test
    void escapesCsvReferencesAndFormulaPrefixes() throws Exception {

        stubTransactionExport();

        RefundOperation refund = refundRecord();

        when(refund.getGatewayRefundReference())
                .thenReturn("=1+1,\"test\"");

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.of(refund));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.empty());

        String csv = exportArchive().get("refunds.csv");

        assertTrue(csv.contains(
                "\"'=1+1,\"\"test\"\"\""));
    }

    @Test
    void closesDatabaseStreamsAfterSuccessfulExport()
            throws Exception {

        stubTransactionExport();

        Runnable refundClose = mock(Runnable.class);
        Runnable payoutClose = mock(Runnable.class);

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.<RefundOperation>empty()
                        .onClose(refundClose));

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.<Payout>empty()
                        .onClose(payoutClose));

        exportArchive();

        verify(refundClose).run();
        verify(payoutClose).run();
    }

    @Test
    void rejectsInvalidIntervalsBeforeExporting() {

        ByteArrayOutputStream output = new ByteArrayOutputStream();

        assertThrows(IllegalArgumentException.class,
                () -> service.export(null, TO, output));

        assertThrows(IllegalArgumentException.class,
                () -> service.export(FROM, null, output));

        assertThrows(IllegalArgumentException.class,
                () -> service.export(TO, FROM, output));

        assertThrows(IllegalArgumentException.class,
                () -> service.export(FROM, FROM, output));

        assertEquals(0, output.size());

        verifyNoInteractions(
                mongoTemplate, transactionReportService);
    }

    @Test
    void rejectsNullOutputBeforeExporting() {

        assertThrows(NullPointerException.class,
                () -> service.export(FROM, TO, null));

        verifyNoInteractions(
                mongoTemplate, transactionReportService);
    }

    @Test
    void rejectsInvalidRefundAndClosesDatabaseStream()
            throws Exception {

        stubTransactionExport();

        RefundOperation invalid = mock(RefundOperation.class);

        Runnable onClose = mock(Runnable.class);

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.of(invalid).onClose(onClose));

        assertThrows(IllegalStateException.class,
                () -> service.export(
                        FROM, TO, new ByteArrayOutputStream()));

        verify(onClose).run();

        verify(mongoTemplate, never())
                .stream(any(Query.class), eq(Payout.class));
    }

    @Test
    void rejectsInvalidPayoutAndClosesDatabaseStream()
            throws Exception {

        stubTransactionExport();

        Payout invalid = mock(Payout.class);

        Runnable onClose = mock(Runnable.class);

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.empty());

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.of(invalid).onClose(onClose));

        assertThrows(IllegalStateException.class,
                () -> service.export(
                        FROM, TO, new ByteArrayOutputStream()));

        verify(onClose).run();
    }

    @Test
    void propagatesTransactionExportFailure()
            throws Exception {

        doThrow(new IOException("Export failed"))
                .when(transactionReportService)
                .exportCsv(eq(FROM), eq(TO), any(Writer.class), any(ReconciliationExportBudget.class));

        assertThrows(IOException.class,
                () -> service.export(
                        FROM, TO, new ByteArrayOutputStream()));

        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void doesNotCloseCallerOwnedOutputStream()
            throws Exception {

        stubTransactionExport();

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.empty());

        when(mongoTemplate.stream(
                any(Query.class), eq(Payout.class)))
                .thenReturn(Stream.empty());

        ByteArrayOutputStream output = spy(new ByteArrayOutputStream());

        service.export(FROM, TO, output);

        verify(output, never()).close();

        assertTrue(output.size() > 0);
    }

    @Test
    void acceptsMaximumExportInterval() {
        assertDoesNotThrow(() ->
                AdminReconciliationExportService.validateExportInterval(
                        FROM, FROM.plusSeconds(90L * 86400)));
    }

    @Test
    void rejectsExcessiveIntervalWithoutQueriesOrOutput() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        assertThrows(
                com.gamagerecruiters.marketplace.common.exception.ApiException.class,
                () -> service.export(
                        FROM, FROM.plusSeconds(90L * 86400 + 1), output));

        assertEquals(0, output.size());
        verifyNoInteractions(mongoTemplate, transactionReportService);
    }

    @Test
    void rejectsCombinedRecordLimitAndClosesStream() throws Exception {
        doAnswer(invocation -> {
            ReconciliationExportBudget budget = invocation.getArgument(3);

            for (int i = 0; i < ReconciliationExportBudget.MAX_RECORDS; i++) {
                budget.consumeRecord();
            }

            return null;
        }).when(transactionReportService)
                .exportCsv(eq(FROM), eq(TO), any(Writer.class),
                        any(ReconciliationExportBudget.class));

        Runnable onClose = mock(Runnable.class);

        when(mongoTemplate.stream(
                any(Query.class), eq(RefundOperation.class)))
                .thenReturn(Stream.of(mock(RefundOperation.class))
                        .onClose(onClose));

        assertThrows(
                com.gamagerecruiters.marketplace.common.exception.ApiException.class,
                () -> service.export(
                        FROM, TO, new ByteArrayOutputStream()));

        verify(onClose).run();
        verify(mongoTemplate, never())
                .stream(any(Query.class), eq(Payout.class));
    }

    @Test
    void rejectsArchiveBytesBeyondMaximum() throws IOException {
        var delegate = java.io.OutputStream.nullOutputStream();
        var limited = ReconciliationExportBudget.limitArchive(delegate);

        byte[] chunk = new byte[1024 * 1024];

        for (int i = 0; i < 25; i++) {
            limited.write(chunk);
        }

        assertThrows(
                com.gamagerecruiters.marketplace.common.exception.ApiException.class,
                () -> limited.write(1));
    }

    private void stubTransactionExport() throws IOException {

        doAnswer(invocation -> {

            Writer writer = invocation.getArgument(2);

            writer.write("transactionId,bookingId\r\n");

            return null;

        }).when(transactionReportService)
                .exportCsv(eq(FROM), eq(TO), any(Writer.class), any(ReconciliationExportBudget.class));
    }

    private RefundOperation refundRecord() {

        RefundOperation refund = mock(RefundOperation.class);

        when(refund.getId()).thenReturn("refund-001");
        when(refund.getPaymentId()).thenReturn("payment-001");
        when(refund.getBookingId()).thenReturn("booking-001");

        when(refund.getAmount())
                .thenReturn(new BigDecimal("4500.00"));

        when(refund.getCurrency()).thenReturn("LKR");

        when(refund.getStatus())
                .thenReturn(RefundStatus.SUCCEEDED);

        when(refund.getGatewayRefundReference())
                .thenReturn("gateway-refund-001");

        when(refund.getCreatedAt()).thenReturn(CREATED);
        when(refund.getUpdatedAt()).thenReturn(CREATED);
        when(refund.getCompletedAt()).thenReturn(CREATED);

        return refund;
    }

    private Payout payoutRecord() {

        Payout payout = mock(Payout.class);

        when(payout.getId()).thenReturn("payout-001");
        when(payout.getProviderId()).thenReturn("provider-001");

        when(payout.getAmount())
                .thenReturn(new BigDecimal("7500.00"));

        when(payout.getCurrency()).thenReturn("LKR");
        when(payout.getStatus()).thenReturn(PayoutStatus.PAID);

        when(payout.getTransferReference())
                .thenReturn("transfer-001");

        when(payout.getCreatedAt()).thenReturn(CREATED);
        when(payout.getUpdatedAt()).thenReturn(CREATED);
        when(payout.getPaidAt()).thenReturn(CREATED);

        return payout;
    }

    private Map<String, String> exportArchive()
            throws IOException {

        ByteArrayOutputStream output = new ByteArrayOutputStream();

        service.export(FROM, TO, output);

        Map<String, String> entries = new LinkedHashMap<>();

        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(output.toByteArray()),
                StandardCharsets.UTF_8)) {

            java.util.zip.ZipEntry entry;

            while ((entry = zip.getNextEntry()) != null) {

                entries.put(
                        entry.getName(),
                        new String(
                                zip.readAllBytes(),
                                StandardCharsets.UTF_8));

                zip.closeEntry();
            }
        }

        return entries;
    }
}