package com.gamagerecruiters.marketplace.modules.finance.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Report response for GET /api/v1/admin/finance/reports/{type}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FinanceReportResponse(
        String reportType,
        boolean available,
        String source,
        Map<String, MetricValue<Object>> headerMetrics,
        List<Map<String, Object>> rows,
        long totalRows
) {
    public static FinanceReportResponse unavailable(String reportType, String source) {
        return new FinanceReportResponse(reportType, false, source, Map.of(), List.of(), 0);
    }
}
