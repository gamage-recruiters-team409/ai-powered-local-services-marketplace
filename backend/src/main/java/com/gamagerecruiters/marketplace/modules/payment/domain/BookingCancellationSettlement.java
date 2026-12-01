package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;

/**
 * Durable financial settlement for a paid booking cancellation.
 *
 * Financial snapshots remain unchanged across processing retries.
 * The booking ID is the document identifier, preventing multiple
 * cancellation settlements for the same booking.
 */
@Document(collection = "booking_cancellation_settlements")
public class BookingCancellationSettlement {

    @Id
    private String bookingId;

    private String idempotencyKey;

    private String paymentId;

    private String customerId;

    private String providerId;

    private String currency;

    private BookingParty cancelledBy;

    private Instant cancelledAt;

    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal capturedAmount;

    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal originalCommissionAmount;

    private int refundPercent;

    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal refundAmount;

    private int penaltyPercent;

    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal penaltyAmount;

    private BookingCancellationSettlementStatus status;

    private String refundOperationId;

    private Instant createdAt;

    private Instant updatedAt;

    private Instant completedAt;

    @Version
    private Long version;

    protected BookingCancellationSettlement() {
        // Required for MongoDB persistence.
    }

    public BookingCancellationSettlement(
            String bookingId,
            String idempotencyKey,
            String paymentId,
            String customerId,
            String providerId,
            String currency,
            BookingParty cancelledBy,
            Instant cancelledAt,
            BigDecimal capturedAmount,
            BigDecimal originalCommissionAmount,
            int refundPercent,
            BigDecimal refundAmount,
            int penaltyPercent,
            BigDecimal penaltyAmount,
            Instant createdAt) {

        this.bookingId = requireText(bookingId, "Booking ID");

        this.idempotencyKey = requireText(idempotencyKey, "Idempotency key");

        this.paymentId = requireText(paymentId, "Payment ID");
        this.customerId = requireText(customerId, "Customer ID");
        this.providerId = requireText(providerId, "Provider ID");
        this.currency = requireText(currency, "Currency");

        this.cancelledBy = Objects.requireNonNull(
                cancelledBy, "Cancellation party is required");

        this.cancelledAt = Objects.requireNonNull(
                cancelledAt, "Cancellation time is required");

        this.capturedAmount = requireMoney(capturedAmount, "Captured amount");

        this.originalCommissionAmount = requireMoney(
                originalCommissionAmount,
                "Original commission amount");

        this.refundPercent = requirePercentage(refundPercent, "Refund percentage");

        this.refundAmount = requireMoney(refundAmount, "Refund amount");

        this.penaltyPercent = requirePercentage(penaltyPercent, "Penalty percentage");

        this.penaltyAmount = requireMoney(penaltyAmount, "Penalty amount");

        this.createdAt = Objects.requireNonNull(
                createdAt, "Creation time is required");

        validateFinancialSnapshot();

        this.updatedAt = createdAt;
        this.status = BookingCancellationSettlementStatus.PENDING;
    }

    /**
     * Validates the immutable settlement identity and financial values.
     */
    public void validateFinancialSnapshot() {

        if (!("cancel-" + bookingId).equals(idempotencyKey)) {
            throw new IllegalArgumentException(
                    "Invalid cancellation idempotency key");
        }

        if (!"LKR".equals(currency)) {
            throw new IllegalArgumentException(
                    "Unsupported settlement currency");
        }

        if (capturedAmount.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Captured amount must be positive");
        }

        if (originalCommissionAmount.compareTo(capturedAmount) > 0
                || refundAmount.compareTo(capturedAmount) > 0
                || penaltyAmount.compareTo(capturedAmount) > 0) {

            throw new IllegalArgumentException(
                    "Settlement amount exceeds captured payment");
        }

        if (createdAt.isBefore(cancelledAt)) {
            throw new IllegalArgumentException(
                    "Settlement cannot precede cancellation");
        }

        if (cancelledBy == BookingParty.CUSTOMER) {

            if (refundPercent != 0
                    && refundPercent != 50
                    && refundPercent != 100) {

                throw new IllegalArgumentException(
                        "Unsupported customer cancellation refund");
            }

            if (penaltyPercent != 0 || penaltyAmount.signum() != 0) {
                throw new IllegalArgumentException(
                        "Customer cancellation cannot charge a provider penalty");
            }

        } else if (cancelledBy == BookingParty.PROVIDER) {

            if (refundPercent != 100
                    || refundAmount.compareTo(capturedAmount) != 0) {

                throw new IllegalArgumentException(
                        "Provider cancellation requires a full refund");
            }

        } else {

            throw new IllegalArgumentException(
                    "Unsupported cancellation party");
        }

        BigDecimal expectedRefund = calculatePercentage(
                capturedAmount, refundPercent);

        BigDecimal expectedPenalty = calculatePercentage(
                capturedAmount, penaltyPercent);

        if (refundAmount.compareTo(expectedRefund) != 0
                || penaltyAmount.compareTo(expectedPenalty) != 0) {

            throw new IllegalArgumentException(
                    "Settlement amounts do not match policy percentages");
        }
    }

    private static BigDecimal calculatePercentage(
            BigDecimal amount,
            int percentage) {

        return amount.multiply(BigDecimal.valueOf(percentage))
                .divide(
                        BigDecimal.valueOf(100),
                        2,
                        java.math.RoundingMode.HALF_UP);
    }

    private static String requireText(String value, String field) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }

        return value.trim();
    }

    private static BigDecimal requireMoney(
            BigDecimal value,
            String field) {

        if (value == null
                || value.signum() < 0
                || value.stripTrailingZeros().scale() > 2) {

            throw new IllegalArgumentException(field + " is invalid");
        }

        return value.setScale(2);
    }

    private static int requirePercentage(int value, String field) {

        if (value < 0 || value > 100) {
            throw new IllegalArgumentException(
                    field + " must be between 0 and 100");
        }

        return value;
    }

    /**
     * Starts or resumes processing of an unfinished settlement.
     */
    public void markProcessing(Instant now) {
        requireTransitionTime(now);

        if (status != BookingCancellationSettlementStatus.PENDING
                && status != BookingCancellationSettlementStatus.PROCESSING
                && status != BookingCancellationSettlementStatus.REFUND_PENDING
                && status != BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION) {

            throw new IllegalStateException(
                    "Settlement cannot enter processing from " + status);
        }

        status = BookingCancellationSettlementStatus.PROCESSING;
        updatedAt = now;
    }

    /**
     * Records a refund that has not yet reached a final outcome.
     */
    public void markRefundPending(String operationId, Instant now) {
        requireProcessing(now);
        bindRefundOperation(operationId);

        status = BookingCancellationSettlementStatus.REFUND_PENDING;
        updatedAt = now;
    }

    /**
     * Preserves an unresolved refund for reconciliation.
     */
    public void markRequiresReconciliation(
            String operationId,
            Instant now) {

        requireProcessing(now);
        bindRefundOperation(operationId);

        status = BookingCancellationSettlementStatus.REQUIRES_RECONCILIATION;
        updatedAt = now;
    }

    /**
     * Records a verified terminal refund failure.
     */
    public void markFailed(String operationId, Instant now) {
        requireProcessing(now);
        bindRefundOperation(operationId);

        status = BookingCancellationSettlementStatus.FAILED;
        updatedAt = now;
    }

    /**
     * Records completion after all required financial operations
     * have been verified by the settlement orchestrator.
     */
    public void markCompleted(String operationId, Instant now) {
        requireProcessing(now);

        if (refundAmount.signum() > 0) {
            bindRefundOperation(operationId);
        } else if (operationId != null || refundOperationId != null) {
            throw new IllegalStateException(
                    "Zero-refund settlement cannot reference a refund operation");
        }

        status = BookingCancellationSettlementStatus.COMPLETED;
        updatedAt = now;
        completedAt = now;
    }

    private void requireProcessing(Instant now) {
        requireTransitionTime(now);

        if (status != BookingCancellationSettlementStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Settlement must be processing before recording an outcome");
        }
    }

    private void requireTransitionTime(Instant now) {
        Objects.requireNonNull(now, "Transition time is required");

        validateFinancialSnapshot();

        if (updatedAt == null || now.isBefore(updatedAt)) {
            throw new IllegalArgumentException(
                    "Settlement transition time cannot move backwards");
        }

        if (completedAt != null) {
            throw new IllegalStateException(
                    "Completed settlement cannot be modified");
        }
    }

    private void bindRefundOperation(String operationId) {
        if (refundAmount.signum() <= 0) {
            throw new IllegalStateException(
                    "Settlement does not require a refund operation");
        }

        String normalizedId = requireText(
                operationId, "Refund operation ID");

        if (refundOperationId != null
                && !refundOperationId.equals(normalizedId)) {

            throw new IllegalStateException(
                    "Settlement refund operation cannot be changed");
        }

        refundOperationId = normalizedId;
    }

    public String getBookingId() {
        return bookingId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public String getProviderId() {
        return providerId;
    }

    public String getCurrency() {
        return currency;
    }

    public BookingParty getCancelledBy() {
        return cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public BigDecimal getCapturedAmount() {
        return capturedAmount;
    }

    public BigDecimal getOriginalCommissionAmount() {
        return originalCommissionAmount;
    }

    public int getRefundPercent() {
        return refundPercent;
    }

    public BigDecimal getRefundAmount() {
        return refundAmount;
    }

    public int getPenaltyPercent() {
        return penaltyPercent;
    }

    public BigDecimal getPenaltyAmount() {
        return penaltyAmount;
    }

    public BookingCancellationSettlementStatus getStatus() {
        return status;
    }

    public String getRefundOperationId() {
        return refundOperationId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Long getVersion() {
        return version;
    }
}