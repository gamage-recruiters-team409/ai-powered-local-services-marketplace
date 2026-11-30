package com.gamagerecruiters.marketplace.modules.finance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;
import com.gamagerecruiters.marketplace.modules.finance.dto.MetricValue;

class FinanceCsvExporterTest {

    private FinanceCsvExporter exporter;

    @BeforeEach
    void setUp() {
        exporter = new FinanceCsvExporter();
    }

    @Test
    @DisplayName("CSV export of payout report with real rows produces valid CSV")
    void payoutReport() {
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "pay-001");
        row.put("providerId", "prov-1");
        row.put("amount", "10000.00");
        row.put("currency", "LKR");
        row.put("status", "PENDING");
        row.put("processedBy", "");
        row.put("transferReference", "");
        row.put("createdAt", "2026-11-20T10:00:00Z");
        rows.add(row);

        Map<String, MetricValue<Object>> headerMetrics = new LinkedHashMap<>();
        headerMetrics.put("grossGmv", MetricValue.unavailable("test"));

        FinanceReportResponse report = new FinanceReportResponse("payout", true, "test", headerMetrics, rows, 1);

        FinanceCsvExporter.Export export = exporter.exportReport(report);
        String csv = new String(export.content(), StandardCharsets.UTF_8);

        assertThat(csv).startsWith("\uFEFF"); // BOM
        assertThat(csv).contains("id,providerId,amount,currency,status,processedBy,transferReference,createdAt");
        assertThat(csv).contains("pay-001");
        assertThat(csv).contains("10000.00");
        assertThat(export.rows()).isEqualTo(1);
        assertThat(export.truncated()).isFalse();
        assertThat(export.filename()).contains("finance-payout-report");
    }

    @Test
    @DisplayName("CSV export of unavailable report throws 503 ApiException")
    void unavailableReportThrows503() {
        FinanceReportResponse report = FinanceReportResponse.unavailable("transaction", "WP07 Payment Gateway Reporting");

        assertThatThrownBy(() -> exporter.exportReport(report))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus().value()).isEqualTo(503);
                    assertThat(api.getErrorCode()).isEqualTo("REPORT_UNAVAILABLE");
                });
    }

    @Test
    @DisplayName("CSV export of null report throws 503 ApiException")
    void nullReportThrows503() {
        assertThatThrownBy(() -> exporter.exportReport(null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("CSV injection: values starting with = + - @ get leading apostrophe")
    void csvInjectionSafety() {
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "=CMD|'/C calc'!A0");
        row.put("providerId", "prov-1");
        row.put("amount", "+100");
        row.put("currency", "LKR");
        row.put("status", "PENDING");
        row.put("processedBy", "");
        row.put("transferReference", "");
        row.put("createdAt", "");
        rows.add(row);

        FinanceReportResponse report = new FinanceReportResponse("payout", true, "test", Map.of(), rows, 1);
        FinanceCsvExporter.Export export = exporter.exportReport(report);
        String csv = new String(export.content(), StandardCharsets.UTF_8);

        // The =CMD should be prefixed with apostrophe
        assertThat(csv).contains("'=CMD");
        // The +100 should be prefixed with apostrophe
        assertThat(csv).contains("'+100");
    }

    @Test
    @DisplayName("CSV export caps at 5000 rows and marks truncated")
    void rowLimit() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 5100; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "pay-" + i);
            row.put("providerId", "prov-" + i);
            row.put("amount", "1000.00");
            row.put("currency", "LKR");
            row.put("status", "PENDING");
            row.put("processedBy", "");
            row.put("transferReference", "");
            row.put("createdAt", "");
            rows.add(row);
        }
        FinanceReportResponse report = new FinanceReportResponse("payout", true, "test", Map.of(), rows, 5100);
        FinanceCsvExporter.Export export = exporter.exportReport(report);

        assertThat(export.rows()).isEqualTo(5000);
        assertThat(export.truncated()).isTrue();
        assertThat(export.totalMatching()).isEqualTo(5100);
    }

    @Test
    @DisplayName("truncation is detected using authoritative total count when rows are already capped at 5000")
    void truncationDetectedFromAuthoritativeTotalCount() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "pay-" + i);
            row.put("providerId", "prov-" + i);
            row.put("amount", "1000.00");
            rows.add(row);
        }
        // Exactly 5000 rows returned by adapter, but totalMatching in database was 7500
        FinanceReportResponse report = new FinanceReportResponse("payout", true, "test", Map.of(), rows, 7500);
        FinanceCsvExporter.Export export = exporter.exportReport(report);

        assertThat(export.rows()).isEqualTo(5000);
        assertThat(export.truncated()).isTrue();
        assertThat(export.totalMatching()).isEqualTo(7500);

        String csv = new String(export.content(), StandardCharsets.UTF_8);
        assertThat(csv).contains("# NOTICE: Export capped at limit of 5000 records. Total matching records: 7500");
    }
}
