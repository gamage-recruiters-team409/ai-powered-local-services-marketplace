package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPaymentSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payment;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;

/**
 * Builds an immutable recurring checkout plan from trusted WP05 snapshots.
 *
 * This service preserves the caller's booking authorization context.
 * It does not persist payments, reserve bookings or submit gateway requests.
 *
 * Existing persisted recurring attempts must be recovered from their original
 * allocations rather than rebuilding a plan from the current payable visits.
 */
@Service
public class RecurringPaymentPlanService {

    private final BookingFacade bookingFacade;
    private final PaymentCreationService creationService;
    private final PaymentCheckoutGateway checkoutGateway;
    private final Clock clock;

    private final PaymentDeadlineService deadlineService =
            new PaymentDeadlineService();

    @Autowired
    public RecurringPaymentPlanService(
            BookingFacade bookingFacade,
            PaymentCreationService creationService,
            PaymentCheckoutGateway checkoutGateway) {

        this(
                bookingFacade,
                creationService,
                checkoutGateway,
                Clock.systemUTC());
    }

    RecurringPaymentPlanService(
            BookingFacade bookingFacade,
            PaymentCreationService creationService,
            PaymentCheckoutGateway checkoutGateway,
            Clock clock) {

        this.bookingFacade = Objects.requireNonNull(bookingFacade);
        this.creationService = Objects.requireNonNull(creationService);
        this.checkoutGateway = Objects.requireNonNull(checkoutGateway);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Builds a new plan for the currently payable visits of a series.
     *
     * @param seriesId requested recurring series identifier
     * @param customerId authenticated customer ID from the security context
     * @return validated immutable financial plan
     */
    public RecurringPaymentPlan buildPlan(
            String seriesId,
            String customerId) {

        String normalizedSeriesId =
                requireIdentifier(seriesId, "Series ID");

        String normalizedCustomerId =
                requireIdentifier(customerId, "Customer ID");

        // Preserve WP05 authorization; never elevate the customer to SYSTEM.
        List<BookingPaymentSnapshot> snapshots =
                bookingFacade.getSeriesPaymentSnapshots(normalizedSeriesId);

        if (snapshots == null || snapshots.isEmpty()) {
            throw new IllegalStateException(
                    "Recurring series has no payable visits");
        }

        // Validate ownership of every visit before financial preparation.
        for (BookingPaymentSnapshot snapshot : snapshots) {

            if (snapshot == null) {
                throw new IllegalStateException(
                        "Trusted recurring payment snapshot is unavailable");
            }

            if (!normalizedCustomerId.equals(snapshot.customerId())) {
                throw new AccessDeniedException(
                        "Customer is not authorized to pay this recurring series");
            }

            if (snapshot.status() != BookingStatus.AWAITING_PAYMENT) {
                throw new IllegalStateException(
                        "Recurring visit is not awaiting payment");
            }
        }

        Instant now = clock.instant();

        List<RecurringPaymentAllocation> allocations =
                new ArrayList<>(snapshots.size());

        for (BookingPaymentSnapshot snapshot : snapshots) {

            deadlineService.validateAuthoritativePaymentInitiation(
                    snapshot.acceptedAt(),
                    snapshot.paymentDueAt(),
                    now);

            if (!"LKR".equals(snapshot.currency())) {
                throw new IllegalStateException(
                        "Unsupported recurring payment currency");
            }

            // Reuse the existing payment and commission calculation policy.
            Payment candidate = creationService.createPayment(
                    snapshot.bookingId(),
                    snapshot.customerId(),
                    snapshot.amount(),
                    snapshot.currency(),
                    snapshot.commissionRate());

            allocations.add(new RecurringPaymentAllocation(
                    snapshot.bookingId(),
                    snapshot.customerId(),
                    snapshot.providerId(),
                    snapshot.categoryId(),
                    candidate.getAmount(),
                    candidate.getCurrency(),
                    candidate.getCommissionRate(),
                    candidate.getCommissionAmount(),
                    snapshot.priceCapturedAt(),
                    snapshot.acceptedAt(),
                    snapshot.paymentDueAt()));
        }

        RecurringPaymentPlan plan = new RecurringPaymentPlan(
                normalizedSeriesId,
                normalizedCustomerId,
                "LKR",
                allocations.get(0).paymentDueAt(),
                allocations);

        // Local capability check only; no external gateway submission.
        if (!checkoutGateway.supportsCurrency(plan.currency())) {
            throw new IllegalArgumentException(
                    "Recurring payment currency is not supported by the gateway");
        }

        // Recheck the authoritative deadline before returning a new plan.
        Instant completedAt = clock.instant();

        for (RecurringPaymentAllocation allocation : plan.allocations()) {

            deadlineService.validateAuthoritativePaymentInitiation(
                    allocation.acceptedAt(),
                    allocation.paymentDueAt(),
                    completedAt);
        }

        return plan;
    }

    private String requireIdentifier(
            String value,
            String fieldName) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    fieldName + " must not be blank");
        }

        return value.trim();
    }
}
