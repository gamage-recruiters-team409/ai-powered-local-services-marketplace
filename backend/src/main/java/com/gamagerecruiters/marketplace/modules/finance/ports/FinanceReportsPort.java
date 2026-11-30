package com.gamagerecruiters.marketplace.modules.finance.ports;

import java.time.Instant;

import com.gamagerecruiters.marketplace.modules.finance.dto.FinanceReportResponse;

public interface FinanceReportsPort {
    FinanceReportResponse getReport(String type, Instant from, Instant to, String category);
}
