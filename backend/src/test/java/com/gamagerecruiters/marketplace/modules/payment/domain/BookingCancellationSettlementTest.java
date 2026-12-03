package com.gamagerecruiters.marketplace.modules.payment.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;

class BookingCancellationSettlementTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    @Test
    void createsPendingSettlement() {
        var settlement = customerSettlement(50);

        assertEquals(
                BookingCancellationSettlementStatus.PENDING,
                settlement.getStatus());

        assertEquals(new BigDecimal("5000.00"),
                settlement.getRefundAmount());

        assertEquals(NOW, settlement.getUpdatedAt());
        assertNull(settlement.getCompletedAt());
        assertNull(settlement.getRefundOperationId());
    }

    @Test
    void completesSuccessfulRefundSettlement() {
        var settlement = customerSettlement(50);

        settlement.markProcessing(NOW.plusSeconds(1));
        settlement.markCompleted("refund-1", NOW.plusSeconds(2));

        assertEquals(
                BookingCancellationSettlementStatus.COMPLETED,
                settlement.getStatus());

        assertEquals("refund-1", settlement.getRefundOperationId());
        assertEquals(NOW.plusSeconds(2), settlement.getCompletedAt());
    }

    @Test
    void completesZeroRefundSettlement() {
        var settlement = customerSettlement(0);

        settlement.markProcessing(NOW.plusSeconds(1));
        settlement.markCompleted(null, NOW.plusSeconds(2));

        assertEquals(
                BookingCancellationSettlementStatus.COMPLETED,
                settlement.getStatus());

        assertNull(settlement.getRefundOperationId());
    }

    @Test
    void rejectsCompletionBeforeProcessing() {
        var settlement = customerSettlement(50);

        assertThrows(IllegalStateException.class,
                () -> settlement.markCompleted("refund-1", NOW));
    }

    @Test
    void rejectsModificationAfterCompletion() {
        var settlement = customerSettlement(50);

        settlement.markProcessing(NOW);
        settlement.markCompleted("refund-1", NOW.plusSeconds(1));

        assertThrows(IllegalStateException.class,
                () -> settlement.markProcessing(NOW.plusSeconds(2)));
    }

    @Test
    void preservesRefundOperationAcrossRetries() {
        var settlement = customerSettlement(50);

        settlement.markProcessing(NOW);
        settlement.markRefundPending("refund-1", NOW.plusSeconds(1));
        settlement.markProcessing(NOW.plusSeconds(2));

        settlement.markRequiresReconciliation(
                "refund-1", NOW.plusSeconds(3));

        settlement.markProcessing(NOW.plusSeconds(4));
        settlement.markCompleted("refund-1", NOW.plusSeconds(5));

        assertEquals("refund-1", settlement.getRefundOperationId());
    }

    @Test
    void rejectsChangingRefundOperation() {
        var settlement = customerSettlement(50);

        settlement.markProcessing(NOW);
        settlement.markRefundPending("refund-1", NOW.plusSeconds(1));
        settlement.markProcessing(NOW.plusSeconds(2));

        assertThrows(IllegalStateException.class,
                () -> settlement.markCompleted(
                        "refund-2", NOW.plusSeconds(3)));

        assertEquals("refund-1", settlement.getRefundOperationId());
    }

    @Test
    void rejectsRefundOperationForZeroRefund() {
        var settlement = customerSettlement(0);
        settlement.markProcessing(NOW);

        assertThrows(IllegalStateException.class,
                () -> settlement.markCompleted("refund-1", NOW));
    }

    @Test
    void rejectsMissingRequiredRefundOperation() {
        var settlement = customerSettlement(50);
        settlement.markProcessing(NOW);

        assertThrows(IllegalArgumentException.class,
                () -> settlement.markCompleted(null, NOW));
    }

    @Test
    void rejectsBackwardTransitionTime() {
        var settlement = customerSettlement(50);

        assertThrows(IllegalArgumentException.class,
                () -> settlement.markProcessing(NOW.minusSeconds(1)));
    }

    @Test
    void failedSettlementCannotResumeProcessing() {
        var settlement = customerSettlement(50);

        settlement.markProcessing(NOW);
        settlement.markFailed("refund-1", NOW.plusSeconds(1));

        assertEquals(
                BookingCancellationSettlementStatus.FAILED,
                settlement.getStatus());

        assertThrows(IllegalStateException.class,
                () -> settlement.markProcessing(NOW.plusSeconds(2)));
    }

    @Test
    void providerCancellationRequiresFullRefund() {
        assertThrows(IllegalArgumentException.class,
                () -> create(
                        BookingParty.PROVIDER,
                        50, "5000.00",
                        30, "3000.00"));
    }

    @Test
    void rejectsCustomerCancellationPenalty() {
        assertThrows(IllegalArgumentException.class,
                () -> create(
                        BookingParty.CUSTOMER,
                        50, "5000.00",
                        30, "3000.00"));
    }

    @Test
    void rejectsRefundAmountMismatch() {
        assertThrows(IllegalArgumentException.class,
                () -> create(
                        BookingParty.CUSTOMER,
                        50, "4000.00",
                        0, "0.00"));
    }

    @Test
    void preservesProviderPenaltySnapshot() {
        var settlement = create(
                BookingParty.PROVIDER,
                100, "10000.00",
                30, "3000.00");

        assertEquals(30, settlement.getPenaltyPercent());
        assertEquals(new BigDecimal("3000.00"),
                settlement.getPenaltyAmount());
    }

    private BookingCancellationSettlement customerSettlement(
            int refundPercent) {

        return create(
                BookingParty.CUSTOMER,
                refundPercent,
                BigDecimal.valueOf(10000)
                        .multiply(BigDecimal.valueOf(refundPercent))
                        .divide(BigDecimal.valueOf(100))
                        .toPlainString(),
                0,
                "0.00");
    }

    private BookingCancellationSettlement create(
            BookingParty party,
            int refundPercent,
            String refundAmount,
            int penaltyPercent,
            String penaltyAmount) {

        return new BookingCancellationSettlement(
                "booking-1",
                "cancel-booking-1",
                "payment-1",
                "customer-1",
                "provider-1",
                "LKR",
                party,
                NOW.minusSeconds(60),
                new BigDecimal("10000.00"),
                new BigDecimal("1000.00"),
                refundPercent,
                new BigDecimal(refundAmount),
                penaltyPercent,
                new BigDecimal(penaltyAmount),
                NOW);
    }
}