package com.gamagerecruiters.marketplace.modules.payment.service;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RefundOperation.RefundStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;

/**
 * Exports persisted financial records for administrative reconciliation.
 *
 * <p>
 * Each CSV includes records created within the requested interval.
 * Recorded statuses reflect the values observed during export.
 * </p>
 *
 * <p>
 * This service does not perform gateway reconciliation or modify
 * financial records. Callers must enforce finance administrator access.
 * </p>
 */
@Service
public class AdminReconciliationExportService {

    private static final String CURRENCY = "LKR";
    private static final int BATCH_SIZE = 100;
    private static final long MAX_EXPORT_DAYS = 90;

    /**
     * Validates the maximum synchronous reconciliation export interval.
     */
    public static void validateExportInterval(Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)
                || java.time.Duration.between(from, to)
                        .compareTo(java.time.Duration.ofDays(MAX_EXPORT_DAYS)) > 0) {
            throw new com.gamagerecruiters.marketplace.common.exception.ApiException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "INVALID_REPORTING_INTERVAL",
                    "Reconciliation export requires a valid interval of at most 90 days");
        }
    }

    private final MongoTemplate mongoTemplate;
    private final AdminTransactionReportService transactionReportService;

    public AdminReconciliationExportService(
            MongoTemplate mongoTemplate,
            AdminTransactionReportService transactionReportService) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
        this.transactionReportService = Objects.requireNonNull(transactionReportService);
    }

    /**
     * Writes a ZIP archive containing transaction, refund and payout CSV files.
     *
     * <p>
     * The supplied output stream remains owned by the caller.
     * </p>
     */
    public void export(
            Instant from,
            Instant to,
            OutputStream output) throws IOException {

        if (from == null || to == null || !from.isBefore(to)) {
            throw new IllegalArgumentException(
                    "A valid reporting interval is required");
        }

        validateExportInterval(from, to);
        Objects.requireNonNull(output, "Output stream is required");

        ReconciliationExportBudget budget = new ReconciliationExportBudget();

        try (ZipOutputStream zip = new ZipOutputStream(
                new NonClosingOutputStream(ReconciliationExportBudget.limitArchive(output)),
                StandardCharsets.UTF_8)) {

            writeEntry(zip, "transactions.csv",
                    writer -> transactionReportService.exportCsv(
                            from, to, writer, budget));

            writeEntry(zip, "refunds.csv",
                    writer -> writeRefunds(from, to, writer, budget));

            writeEntry(zip, "payouts.csv",
                    writer -> writePayouts(from, to, writer, budget));

            zip.finish();
        }
    }

    /**
     * Streams payout requests created within the requested reporting interval.
     *
     * <p>
     * Uses the same row validation, CSV escaping and record limit as
     * reconciliation exports. Statuses reflect the persisted values
     * observed during export.
     * </p>
     *
     * <p>
     * Standalone exports enforce both record and character limits.
     * The caller must enforce finance administrator authorization,
     * retain ownership of the writer and discard incomplete output
     * if the export fails.
     * </p>
     */
    public void exportPayoutCsv(
            Instant from,
            Instant to,
            Writer writer) throws IOException {

        validateExportInterval(from, to);
        Objects.requireNonNull(writer, "Writer is required");

        writePayouts(
                from,
                to,
                new BoundedReportWriter(writer),
                new ReconciliationExportBudget());
    }

    private void writeRefunds(
            Instant from,
            Instant to,
            Writer writer,
            ReconciliationExportBudget budget) throws IOException {

        writer.write(
                "refundId,paymentId,bookingId,disputeId,"
                        + "amount,currency,status,gatewayRefundReference,"
                        + "createdAt,updatedAt,completedAt\r\n");

        try (Stream<RefundOperation> records = mongoTemplate.stream(
                reportingQuery(from, to).limit(budget.queryLimit()), RefundOperation.class)) {

            var iterator = records.iterator();

            while (iterator.hasNext()) {
                budget.consumeRecord();
                RefundOperation refund = iterator.next();

                validateRefund(refund);

                writeRow(writer,
                        csvText(refund.getId()),
                        csvText(refund.getPaymentId()),
                        csvText(refund.getBookingId()),
                        csvText(refund.getDisputeId()),
                        refund.getAmount().toPlainString(),
                        csvText(refund.getCurrency()),
                        csvText(refund.getStatus().name()),
                        csvText(refund.getGatewayRefundReference()),
                        csvInstant(refund.getCreatedAt()),
                        csvInstant(refund.getUpdatedAt()),
                        csvInstant(refund.getCompletedAt()));
            }
        }
    }

    private void writePayouts(
            Instant from,
            Instant to,
            Writer writer,
            ReconciliationExportBudget budget) throws IOException {

        writer.write(
                "payoutId,providerId,amount,currency,status,"
                        + "transferReference,createdAt,updatedAt,paidAt\r\n");

        try (Stream<Payout> records = mongoTemplate.stream(
                PayoutReportingQuery.filter(from, to)
                        .with(PayoutReportingQuery.sort())
                        .cursorBatchSize(BATCH_SIZE)
                        .limit(budget.queryLimit()), Payout.class)) {

            var iterator = records.iterator();

            while (iterator.hasNext()) {
                budget.consumeRecord();
                AdminPayoutReportRow payout =
                        AdminPayoutReportRow.from(iterator.next());

                writeRow(writer,
                        csvText(payout.payoutId()),
                        csvText(payout.providerId()),
                        payout.amount().toPlainString(),
                        csvText(payout.currency()),
                        csvText(payout.status().name()),
                        csvText(payout.transferReference()),
                        csvInstant(payout.createdAt()),
                        csvInstant(payout.updatedAt()),
                        csvInstant(payout.paidAt()));
            }
        }
    }

    private Query reportingQuery(Instant from, Instant to) {

        return Query.query(
                Criteria.where("currency").is(CURRENCY)
                        .and("createdAt").gte(from).lt(to))
                .with(Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")))
                .cursorBatchSize(BATCH_SIZE);
    }

    private void validateRefund(RefundOperation refund) {

        if (refund == null
                || isBlank(refund.getId())
                || isBlank(refund.getPaymentId())
                || isBlank(refund.getBookingId())
                || !CURRENCY.equals(refund.getCurrency())
                || !validAmount(refund.getAmount())
                || refund.getStatus() == null
                || refund.getCreatedAt() == null
                || refund.getUpdatedAt() == null
                || (refund.getStatus() == RefundStatus.SUCCEEDED
                        && refund.getCompletedAt() == null)) {

            throw new IllegalStateException(
                    "Inconsistent refund record in reconciliation export");
        }
    }


    private boolean validAmount(BigDecimal amount) {

        return amount != null
                && amount.signum() > 0
                && amount.stripTrailingZeros().scale() <= 2;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void writeEntry(
            ZipOutputStream zip,
            String filename,
            CsvEntryWriter entryWriter) throws IOException {

        zip.putNextEntry(new ZipEntry(filename));

        Writer writer = new OutputStreamWriter(
                zip, StandardCharsets.UTF_8);

        entryWriter.write(writer);

        writer.flush();
        zip.closeEntry();
    }

    private void writeRow(
            Writer writer,
            String... cells) throws IOException {

        writer.write(String.join(",", cells));
        writer.write("\r\n");
    }

    private String csvInstant(Instant value) {
        return csvText(value == null ? null : value.toString());
    }

    /**
     * Escapes CSV text and neutralizes common spreadsheet formula prefixes.
     */
    private String csvText(String value) {

        if (value == null) {
            return "";
        }

        String stripped = value.stripLeading();

        boolean unsafePrefix = !stripped.isEmpty()
                && "=+-@".indexOf(stripped.charAt(0)) >= 0;

        boolean unsafeControl = value.startsWith("\t")
                || value.startsWith("\r")
                || value.startsWith("\n");

        if (unsafePrefix || unsafeControl) {
            value = "'" + value;
        }

        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    @FunctionalInterface
    private interface CsvEntryWriter {

        void write(Writer writer) throws IOException;
    }

    /**
     * Allows ZIP resources to close without closing the caller's stream.
     */
    private static final class NonClosingOutputStream
            extends OutputStream {

        private final OutputStream delegate;

        private NonClosingOutputStream(OutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public void write(int value) throws IOException {
            delegate.write(value);
        }

        @Override
        public void write(
                byte[] bytes,
                int offset,
                int length) throws IOException {

            delegate.write(bytes, offset, length);
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.flush();
        }
    }
}