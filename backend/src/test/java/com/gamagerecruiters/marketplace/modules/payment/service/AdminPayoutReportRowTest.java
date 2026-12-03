package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.AdminPayoutReportRow;

/**
 * Verifies shared payout report row mapping and persisted data validation.
 */
class AdminPayoutReportRowTest {

    private static final Instant CREATED_AT = Instant.parse("2026-11-10T10:00:00Z");

    private static final Instant UPDATED_AT = Instant.parse("2026-11-11T10:00:00Z");

    @ParameterizedTest
    @EnumSource(PayoutStatus.class)
    void mapsAllPersistedPayoutStatuses(PayoutStatus status) {

        Payout payout = validPayout();

        when(payout.getStatus()).thenReturn(status);

        if (status == PayoutStatus.PAID) {
            when(payout.getPaidAt()).thenReturn(UPDATED_AT);
            when(payout.getTransferReference())
                    .thenReturn("BANK-TRANSFER-001");
        }

        AdminPayoutReportRow row = AdminPayoutReportRow.from(payout);

        assertEquals("payout-1", row.payoutId());
        assertEquals("provider-1", row.providerId());
        assertEquals(new BigDecimal("7500.50"), row.amount());
        assertEquals("LKR", row.currency());
        assertEquals(status, row.status());
        assertEquals(CREATED_AT, row.createdAt());
        assertEquals(UPDATED_AT, row.updatedAt());

        if (status == PayoutStatus.PAID) {
            assertEquals(UPDATED_AT, row.paidAt());
            assertEquals(
                    "BANK-TRANSFER-001",
                    row.transferReference());
        } else {
            assertNull(row.paidAt());
            assertNull(row.transferReference());
        }
    }

    @Test
    void rejectsNullPayout() {

        assertThrows(
                IllegalStateException.class,
                () -> AdminPayoutReportRow.from(null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { " ", "   ", "\t" })
    void rejectsMissingPayoutId(String id) {

        Payout payout = validPayout();

        when(payout.getId()).thenReturn(id);

        assertInvalid(payout);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { " ", "   ", "\t" })
    void rejectsMissingProviderId(String providerId) {

        Payout payout = validPayout();

        when(payout.getProviderId()).thenReturn(providerId);

        assertInvalid(payout);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "USD", "EUR", "lkr", " LKR", " " })
    void rejectsUnsupportedCurrency(String currency) {

        Payout payout = validPayout();

        when(payout.getCurrency()).thenReturn(currency);

        assertInvalid(payout);
    }

    @Test
    void rejectsMissingAmount() {

        Payout payout = validPayout();

        when(payout.getAmount()).thenReturn(null);

        assertInvalid(payout);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0",
            "0.00",
            "-0.01",
            "-5000.00",
            "7500.001",
            "7500.123"
    })
    void rejectsInvalidFinancialAmount(String amount) {

        Payout payout = validPayout();

        when(payout.getAmount())
                .thenReturn(new BigDecimal(amount));

        assertInvalid(payout);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0.01",
            "5000",
            "7500.50",
            "7500.5000",
            "1000000.00"
    })
    void preservesValidPersistedAmounts(String amount) {

        Payout payout = validPayout();

        BigDecimal persistedAmount = new BigDecimal(amount);

        when(payout.getAmount())
                .thenReturn(persistedAmount);

        AdminPayoutReportRow row = AdminPayoutReportRow.from(payout);

        assertEquals(persistedAmount, row.amount());
    }

    @Test
    void rejectsMissingStatus() {

        Payout payout = validPayout();

        when(payout.getStatus()).thenReturn(null);

        assertInvalid(payout);
    }

    @Test
    void rejectsMissingCreationTimestamp() {

        Payout payout = validPayout();

        when(payout.getCreatedAt()).thenReturn(null);

        assertInvalid(payout);
    }

    @Test
    void rejectsMissingUpdateTimestamp() {

        Payout payout = validPayout();

        when(payout.getUpdatedAt()).thenReturn(null);

        assertInvalid(payout);
    }

    @Test
    void rejectsPaidPayoutWithoutPaidTimestamp() {

        Payout payout = validPayout();

        when(payout.getStatus()).thenReturn(PayoutStatus.PAID);

        when(payout.getTransferReference())
                .thenReturn("BANK-TRANSFER-001");

        assertInvalid(payout);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { " ", "   ", "\t" })
    void rejectsPaidPayoutWithoutTransferReference(
            String reference) {

        Payout payout = validPayout();

        when(payout.getStatus()).thenReturn(PayoutStatus.PAID);
        when(payout.getPaidAt()).thenReturn(UPDATED_AT);
        when(payout.getTransferReference()).thenReturn(reference);

        assertInvalid(payout);
    }

    @Test
    void preservesHistoricalTransferReference() {

        Payout payout = validPayout();

        when(payout.getStatus()).thenReturn(PayoutStatus.PAID);
        when(payout.getPaidAt()).thenReturn(UPDATED_AT);

        String reference = "BANK-2026-000123";

        when(payout.getTransferReference()).thenReturn(reference);

        AdminPayoutReportRow row = AdminPayoutReportRow.from(payout);

        assertEquals(reference, row.transferReference());
    }

    private void assertInvalid(Payout payout) {

        assertThrows(
                IllegalStateException.class,
                () -> AdminPayoutReportRow.from(payout));
    }

    private Payout validPayout() {

        Payout payout = mock(Payout.class);

        when(payout.getId()).thenReturn("payout-1");
        when(payout.getProviderId()).thenReturn("provider-1");

        when(payout.getAmount())
                .thenReturn(new BigDecimal("7500.50"));

        when(payout.getCurrency()).thenReturn("LKR");
        when(payout.getStatus()).thenReturn(PayoutStatus.PENDING);
        when(payout.getCreatedAt()).thenReturn(CREATED_AT);
        when(payout.getUpdatedAt()).thenReturn(UPDATED_AT);

        return payout;
    }
}