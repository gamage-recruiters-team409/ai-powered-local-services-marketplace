package com.gamagerecruiters.marketplace.modules.finance.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import org.springframework.http.HttpStatus;

/**
 * CSV export utility for Finance reports.
 * Formula-injection safe: prefix with single-quote if starting with =, +, -, @, \t, \r.
 * Capped at 5000 rows.
 * Returns 503 if the report source is unavailable (no header-only CSVs).
 */
@Service
public class FinanceCsvExporter {

    public static final int EXPORT_MAX_ROWS = 5000;
    private static final String BOM = "\uFEFF";
    private static final String FORMULA_START = "=+-@\t\r";

    public record Export(byte[] content, String filename, int rows, long totalMatching, boolean truncated) {}

    private final Clock clock;

    public FinanceCsvExporter() {
        this(Clock.systemUTC());
    }

    public FinanceCsvExporter(Clock clock) {
        this.clock = clock;
    }

    public Export exportReport(FinanceReportResponse report) {
        if (report == null || !report.available()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "REPORT_UNAVAILABLE",
                    "The requested financial report source is currently unavailable: " + (report != null ? report.source() : "Unknown")
            );
        }

        List<Map<String, Object>> rows = report.rows() != null ? report.rows() : List.of();
        long totalMatching = report.totalRows() > 0 ? report.totalRows() : rows.size();
        boolean truncated = totalMatching > EXPORT_MAX_ROWS || rows.size() > EXPORT_MAX_ROWS;
        List<Map<String, Object>> exportRows = rows.size() > EXPORT_MAX_ROWS ? rows.subList(0, EXPORT_MAX_ROWS) : rows;

        StringBuilder sb = new StringBuilder();
        sb.append(BOM);
        if (truncated) {
            sb.append("# NOTICE: Export capped at limit of ").append(EXPORT_MAX_ROWS)
              .append(" records. Total matching records: ").append(totalMatching).append("\r\n");
        }

        if ("payout".equalsIgnoreCase(report.reportType())) {
            sb.append("id,providerId,amount,currency,status,processedBy,transferReference,createdAt\r\n");
            for (Map<String, Object> r : exportRows) {
                sb.append(escape(r.get("id"))).append(',')
                  .append(escape(r.get("providerId"))).append(',')
                  .append(escape(r.get("amount"))).append(',')
                  .append(escape(r.get("currency"))).append(',')
                  .append(escape(r.get("status"))).append(',')
                  .append(escape(r.get("processedBy"))).append(',')
                  .append(escape(r.get("transferReference"))).append(',')
                  .append(escape(r.get("createdAt"))).append("\r\n");
            }
        } else {
            // Generic fallback
            if (!exportRows.isEmpty()) {
                List<String> keys = new ArrayList<>(exportRows.get(0).keySet());
                sb.append(String.join(",", keys)).append("\r\n");
                for (Map<String, Object> r : exportRows) {
                    List<String> vals = new ArrayList<>();
                    for (String k : keys) {
                        vals.add(escape(r.get(k)));
                    }
                    sb.append(String.join(",", vals)).append("\r\n");
                }
            } else {
                sb.append("info\r\n\"No records found\"\r\n");
            }
        }

        byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
        String today = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        String filename = "finance-" + report.reportType() + "-report-" + today + ".csv";

        return new Export(bytes, filename, exportRows.size(), totalMatching, truncated);
    }

    private String escape(Object raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.toString();
        if (!s.isEmpty() && FORMULA_START.indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        boolean hasComma = s.indexOf(',') >= 0;
        boolean hasQuote = s.indexOf('"') >= 0;
        boolean hasNewline = s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0;
        if (hasComma || hasQuote || hasNewline) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
