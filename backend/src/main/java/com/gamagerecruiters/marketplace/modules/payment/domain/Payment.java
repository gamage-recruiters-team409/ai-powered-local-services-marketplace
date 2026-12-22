
package com.gamagerecruiters.marketplace.modules.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

/**
 * Represents a payment record stored in the MongoDB payments collection.
 *
 * Monetary values are explicitly mapped to BSON Decimal128
 * to preserve decimal precision during database persistence.
 */
@Document(collection = "payments")
public class Payment {

    @Id
    private String id;

    @Indexed
    private String bookingId;

    /**
     * Customer identifier captured from verified BookingFacade data
     * when the payment is created.
     *
     * <p>
     * This value must never be populated from untrusted client input.
     * It enables customer-scoped payment queries without repeatedly
     * retrieving booking ownership information.
     * </p>
     */
    private String customerId;

    /**
     * Historical service category captured from the trusted booking snapshot.
     * Null for legacy payments without a verified category.
     */
    private String categoryId;

    /**
     * Internal recurring series payment owning this visit allocation.
     *
     * Null for individual and legacy payments.
     * This is an internal association, not a gateway reference.
     */
    private String recurringSeriesPaymentId;

    private String gatewayRef;

    /**
     * Stripe PaymentIntent identifier obtained from a verified
     * paid Checkout Session.
     *
     * Used for trusted refund execution and reconciliation.
     * Null for payments without a verified PaymentIntent reference.
     */
    private String gatewayPaymentIntentId;

    /**
     * Unique token identifying an active Stripe Checkout reservation.
     * Null when no reservation is active.
     */
    private String checkoutReservationToken;

    /**
     * Timestamp when the Checkout reservation was acquired.
     * Used for safe recovery and reconciliation.
     */
    private Instant checkoutReservedAt;

    /**
     * False means gateway submission has not been authorized.
     * True means submission may have occurred.
     * Null represents an unknown legacy state or no active reservation.
     */
    private Boolean checkoutSubmissionStarted;

    /**
     * Identifies the active refund operation reserved against this payment.
     * Null when no refund reservation is active.
     *
     * Must be acquired and released through conditional persistence updates.
     */
    private String refundReservationToken;

    // Internal markers for atomic earnings recognition and release.
    private String earningsRecognitionWriteToken;
    private String earningsReleaseWriteToken;

    /**
     * Timestamp when the refund reservation was acquired.
     * Used for recovery and reconciliation of incomplete refunds.
     */
    private Instant refundReservedAt;

    // Store the payment amount as MongoDB Decimal128.
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal amount;

    private String currency;

    private String paymentMethod;

    private PaymentStatus status;

    // Store the refunded amount as MongoDB Decimal128.
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal refundedAmount;

    // Store the commission amount as MongoDB Decimal128.
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal commissionAmount;

    // Store the commission rate as MongoDB Decimal128.
    @Field(targetType = FieldType.DECIMAL128)
    private BigDecimal commissionRate;

    private Instant createdAt;

    private Instant updatedAt;

    /**
     * Receipt identifier assigned by a trusted payment workflow.
     * Null until a receipt is actually issued.
     */
    private String receiptReference;

    /**
     * Refund identifier assigned by a trusted refund workflow.
     */
    private String refundReference;

    /**
     * Customer-visible refund processing state.
     * Null when no verified refund state is available.
     */
    private String refundStatus;

    /**
     * Verified payment capture timestamp.
     * Must not be inferred from creation or update timestamps.
     */
    private Instant paidAt;

    public Payment() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRecurringSeriesPaymentId() {
        return recurringSeriesPaymentId;
    }

    /**
     * Associates this visit payment with its recurring series payment.
     * Only trusted internal payment creation workflows may call this method.
     *
     * An established association cannot be replaced or removed.
     */
    public void setRecurringSeriesPaymentId(String seriesPaymentId) {

        if (seriesPaymentId == null
                || !seriesPaymentId.matches(
                        "wp07-series-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {

            throw new IllegalArgumentException(
                    "Invalid recurring series payment ID");
        }

        if (recurringSeriesPaymentId != null
                && !recurringSeriesPaymentId.equals(seriesPaymentId)) {

            throw new IllegalStateException(
                    "Recurring series payment association cannot be changed");
        }

        this.recurringSeriesPaymentId = seriesPaymentId;
    }

    public String getBookingId() {
        return bookingId;
    }

    public void setBookingId(String bookingId) {
        this.bookingId = bookingId;
    }


    /**
     * Returns the customer identifier captured at payment creation.
     *
     * @return verified customer identifier, or null for legacy records
     */
    public String getCustomerId() {
        return customerId;
    }

    /**
     * Sets the verified customer identifier for this payment.
     *
     * <p>
     * Only trusted internal payment creation workflows should call
     * this method using customer information from BookingFacade.
     * </p>
     *
     * @param customerId verified customer identifier
     */
    public void setCustomerId(String customerId) {
        this.customerId = customerId;
    }

    public String getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(String categoryId) {
        this.categoryId = categoryId;
    }

    public String getGatewayRef() {
        return gatewayRef;
    }

    public void setGatewayRef(String gatewayRef) {
        this.gatewayRef = gatewayRef;
    }

    /**
     * Returns the verified gateway PaymentIntent reference.
     *
     * @return PaymentIntent identifier, or null when unavailable
     */
    public String getGatewayPaymentIntentId() {
        return gatewayPaymentIntentId;
    }

    /**
     * Sets the PaymentIntent reference from a trusted gateway workflow.
     *
     * @param gatewayPaymentIntentId verified PaymentIntent identifier
     */
    public void setGatewayPaymentIntentId(String gatewayPaymentIntentId) {
        this.gatewayPaymentIntentId = gatewayPaymentIntentId;
    }

    public String getCheckoutReservationToken() {
        return checkoutReservationToken;
    }

    public void setCheckoutReservationToken(String checkoutReservationToken) {
        this.checkoutReservationToken = checkoutReservationToken;
    }

    public Boolean getCheckoutSubmissionStarted() {
        return checkoutSubmissionStarted;
    }

    public void setCheckoutSubmissionStarted(
            Boolean checkoutSubmissionStarted) {
        this.checkoutSubmissionStarted = checkoutSubmissionStarted;
    }

    public Instant getCheckoutReservedAt() {
        return checkoutReservedAt;
    }

    public void setCheckoutReservedAt(Instant checkoutReservedAt) {
        this.checkoutReservedAt = checkoutReservedAt;
    }

    /**
     * Returns the active refund reservation token.
     */
    public String getRefundReservationToken() {
        return refundReservationToken;
    }

    /**
     * Sets the token used by the trusted refund persistence workflow.
     */
    public void setRefundReservationToken(String refundReservationToken) {
        this.refundReservationToken = refundReservationToken;
    }

    /**
     * Returns the refund reservation acquisition timestamp.
     */
    public Instant getRefundReservedAt() {
        return refundReservedAt;
    }

    /**
     * Sets the refund reservation acquisition timestamp.
     */
    public void setRefundReservedAt(Instant refundReservedAt) {
        this.refundReservedAt = refundReservedAt;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public void setStatus(PaymentStatus status) {
        this.status = status;
    }

    public BigDecimal getRefundedAmount() {
        return refundedAmount;
    }

    public void setRefundedAmount(BigDecimal refundedAmount) {
        this.refundedAmount = refundedAmount;
    }

    public BigDecimal getCommissionAmount() {
        return commissionAmount;
    }

    public void setCommissionAmount(BigDecimal commissionAmount) {
        this.commissionAmount = commissionAmount;
    }

    public BigDecimal getCommissionRate() {
        return commissionRate;
    }

    public void setCommissionRate(BigDecimal commissionRate) {
        this.commissionRate = commissionRate;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getReceiptReference() {
        return receiptReference;
    }

    public void setReceiptReference(String receiptReference) {
        this.receiptReference = receiptReference;
    }

    public String getRefundReference() {
        return refundReference;
    }

    public void setRefundReference(String refundReference) {
        this.refundReference = refundReference;
    }

    public String getRefundStatus() {
        return refundStatus;
    }

    public void setRefundStatus(String refundStatus) {
        this.refundStatus = refundStatus;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public void setPaidAt(Instant paidAt) {
        this.paidAt = paidAt;
    }
}
